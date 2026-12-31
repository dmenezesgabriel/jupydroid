package com.jupydroid.app.data.space

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/** One keyring operation requested by a Space's Python keyring plugin. */
sealed interface SpaceKeyringRequest {
  val service: String
  val username: String

  data class Get(override val service: String, override val username: String) : SpaceKeyringRequest

  data class Set(
    override val service: String,
    override val username: String,
    val password: String,
  ) : SpaceKeyringRequest

  data class Delete(override val service: String, override val username: String) : SpaceKeyringRequest
}

/** One response the app writes back to the Space's keyring plugin. */
sealed interface SpaceKeyringResponse {
  data class Found(val password: String) : SpaceKeyringResponse

  data object Missing : SpaceKeyringResponse

  data object Stored : SpaceKeyringResponse

  data class Deleted(val removed: Boolean) : SpaceKeyringResponse

  data class Failed(val message: String) : SpaceKeyringResponse
}

/** A request frame that is not a well-formed keyring request - answered, never a crash. */
class MalformedKeyringRequest(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The tiny framed JSON protocol between a Space's `jupydroid_keyring` Python plugin and the app's
 * keyring service: one `u32be` length followed by UTF-8 JSON, bounded before allocation.
 *
 * ```
 * SpaceKeyringCodec.writeRequest(output, SpaceKeyringRequest.Get("google-colab-cli", "oauth_token"))
 * ```
 */
object SpaceKeyringCodec {
  const val MAX_FRAME_BYTES: Int = 1 shl 20

  fun writeRequest(output: OutputStream, request: SpaceKeyringRequest) {
    val text = requestJson(request).toString()
    writeFrame(output, text.toByteArray(Charsets.UTF_8))
  }

  fun readRequest(input: InputStream): SpaceKeyringRequest? {
    val text = readFrame(input) ?: return null
    return requestFrom(text)
  }

  fun writeResponse(output: OutputStream, response: SpaceKeyringResponse) {
    val text = responseJson(response).toString()
    writeFrame(output, text.toByteArray(Charsets.UTF_8))
  }

  fun readResponse(input: InputStream): SpaceKeyringResponse? {
    val text = readFrame(input) ?: return null
    return responseFrom(text)
  }

  private fun requestJson(request: SpaceKeyringRequest): JsonObject = buildJsonObject {
    when (request) {
      is SpaceKeyringRequest.Get -> putRequest("get", request)
      is SpaceKeyringRequest.Set -> {
        putRequest("set", request)
        put("password", request.password)
      }
      is SpaceKeyringRequest.Delete -> putRequest("delete", request)
    }
  }

  private fun JsonObjectBuilder.putRequest(
    operation: String,
    request: SpaceKeyringRequest,
  ) {
    put("operation", operation)
    put("service", request.service)
    put("username", request.username)
  }

  private fun responseJson(response: SpaceKeyringResponse): JsonObject = buildJsonObject {
    when (response) {
      is SpaceKeyringResponse.Found -> {
        put("kind", "found")
        put("password", response.password)
      }
      SpaceKeyringResponse.Missing -> put("kind", "missing")
      SpaceKeyringResponse.Stored -> put("kind", "stored")
      is SpaceKeyringResponse.Deleted -> {
        put("kind", "deleted")
        put("removed", response.removed)
      }
      is SpaceKeyringResponse.Failed -> {
        put("kind", "failed")
        put("message", response.message)
      }
    }
  }

  private fun requestFrom(text: String): SpaceKeyringRequest {
    val node = objectOf(text)
    val service = requiredString(node, "service")
    val username = requiredString(node, "username")
    val operation = requiredString(node, "operation")
    if (operation == "get") return SpaceKeyringRequest.Get(service, username)
    if (operation == "delete") return SpaceKeyringRequest.Delete(service, username)
    if (operation == "set") return SpaceKeyringRequest.Set(service, username, requiredString(node, "password"))
    throw MalformedKeyringRequest("unknown keyring operation '$operation'; expected get, set or delete")
  }

  private fun responseFrom(text: String): SpaceKeyringResponse {
    val node = objectOf(text)
    val kind = requiredString(node, "kind")
    if (kind == "found") return SpaceKeyringResponse.Found(requiredString(node, "password"))
    if (kind == "missing") return SpaceKeyringResponse.Missing
    if (kind == "stored") return SpaceKeyringResponse.Stored
    if (kind == "deleted") return SpaceKeyringResponse.Deleted(requiredBoolean(node, "removed"))
    if (kind == "failed") return SpaceKeyringResponse.Failed(optionalString(node, "message") ?: "the keyring failed")
    throw MalformedKeyringRequest("unknown keyring response kind '$kind'")
  }

  private fun objectOf(text: String): JsonObject {
    val element = parseElement(text)
    return element as? JsonObject
      ?: throw MalformedKeyringRequest("keyring frame is not a JSON object: '$text'")
  }

  private fun parseElement(text: String): JsonElement = try {
    Json.parseToJsonElement(text)
  } catch (failure: SerializationException) {
    throw MalformedKeyringRequest("keyring frame is not valid JSON: '$text' (${failure.message})")
  }

  private fun requiredString(node: JsonObject, name: String): String {
    val value = optionalString(node, name)
    if (value.isNullOrEmpty()) throw MalformedKeyringRequest("keyring frame has no '$name' string: '$node'")
    return value
  }

  private fun optionalString(node: JsonObject, name: String): String? {
    val primitive = node[name] as? JsonPrimitive ?: return null
    if (!primitive.isString) return null
    return primitive.content
  }

  private fun requiredBoolean(node: JsonObject, name: String): Boolean {
    val primitive = node[name] as? JsonPrimitive
    return primitive?.booleanOrNull
      ?: throw MalformedKeyringRequest("keyring frame has no '$name' boolean: '$node'")
  }

  private fun writeFrame(output: OutputStream, payload: ByteArray) {
    if (payload.size > MAX_FRAME_BYTES) {
      throw MalformedKeyringRequest("frame length ${payload.size} exceeds $MAX_FRAME_BYTES bytes")
    }
    val header = ByteBuffer.allocate(Int.SIZE_BYTES)
    header.putInt(payload.size)
    output.write(header.array())
    output.write(payload)
    output.flush()
  }

  private fun readFrame(input: InputStream): String? {
    val first = input.read()
    if (first == -1) return null
    val data = DataInputStream(input)
    val header = ByteArray(Int.SIZE_BYTES)
    header[0] = first.toByte()
    readInto(data, header, Int.SIZE_BYTES - 1, "frame header")
    val size = ByteBuffer.wrap(header).int
    if (size < 0 || size > MAX_FRAME_BYTES) {
      throw MalformedKeyringRequest("frame length $size is outside 0..$MAX_FRAME_BYTES bytes")
    }
    val payload = ByteArray(size)
    readInto(data, payload, size, "$size-byte payload")
    return String(payload, Charsets.UTF_8)
  }

  private fun readInto(data: DataInputStream, target: ByteArray, count: Int, what: String) {
    try {
      data.readFully(target, target.size - count, count)
    } catch (failure: EOFException) {
      throw MalformedKeyringRequest("keyring frame ended inside its $what (${failure.message})", failure)
    }
  }
}
