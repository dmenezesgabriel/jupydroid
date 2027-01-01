package com.jupydroid.app.data.space

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The JSON half of the Space keyring protocol: requests and responses to and from the closed
 * vocabulary the Python plugin speaks (ADR-0247).
 */
internal object SpaceKeyringJson {
  private val requestDecoders: Map<String, (JsonObject, String, String) -> SpaceKeyringRequest> = mapOf(
    "get" to { _, service, username -> SpaceKeyringRequest.Get(service, username) },
    "delete" to { _, service, username -> SpaceKeyringRequest.Delete(service, username) },
    "set" to { node, service, username ->
      SpaceKeyringRequest.Set(service, username, requiredString(node, "password"))
    },
  )

  private val responseDecoders: Map<String, (JsonObject) -> SpaceKeyringResponse> = mapOf(
    "found" to { node -> SpaceKeyringResponse.Found(requiredString(node, "password")) },
    "missing" to { _ -> SpaceKeyringResponse.Missing },
    "stored" to { _ -> SpaceKeyringResponse.Stored },
    "deleted" to { node -> SpaceKeyringResponse.Deleted(requiredBoolean(node, "removed")) },
    "failed" to { node ->
      SpaceKeyringResponse.Failed(optionalString(node, "message") ?: "the keyring service failed")
    },
  )

  fun encodeRequest(request: SpaceKeyringRequest): String {
    val json = buildJsonObject {
      when (request) {
        is SpaceKeyringRequest.Get -> putOperation("get", request)
        is SpaceKeyringRequest.Set -> {
          putOperation("set", request)
          put("password", request.secret)
        }
        is SpaceKeyringRequest.Delete -> putOperation("delete", request)
      }
    }
    return json.toString()
  }

  fun encodeResponse(response: SpaceKeyringResponse): String {
    val json = buildJsonObject {
      put("kind", kindOf(response))
      if (response is SpaceKeyringResponse.Found) put("password", response.password)
      if (response is SpaceKeyringResponse.Deleted) put("removed", response.removed)
      if (response is SpaceKeyringResponse.Failed) put("message", response.message)
    }
    return json.toString()
  }

  private fun kindOf(response: SpaceKeyringResponse): String = when (response) {
    is SpaceKeyringResponse.Found -> "found"
    SpaceKeyringResponse.Missing -> "missing"
    SpaceKeyringResponse.Stored -> "stored"
    is SpaceKeyringResponse.Deleted -> "deleted"
    is SpaceKeyringResponse.Failed -> "failed"
  }

  fun decodeRequest(text: String): SpaceKeyringRequest {
    val node = parseObject(text)
    val service = requiredString(node, "service")
    val username = requiredString(node, "username")
    val operation = requiredString(node, "operation")
    val decode = requestDecoders[operation]
      ?: throw MalformedKeyringRequest("unknown keyring operation '$operation'; expected get, set or delete")
    return decode(node, service, username)
  }

  fun decodeResponse(text: String): SpaceKeyringResponse {
    val node = parseObject(text)
    val kind = requiredString(node, "kind")
    val decode = responseDecoders[kind]
      ?: throw MalformedKeyringRequest("unknown keyring response kind '$kind'")
    return decode(node)
  }

  private fun JsonObjectBuilder.putOperation(operation: String, request: SpaceKeyringRequest) {
    put("operation", operation)
    put("service", request.service)
    put("username", request.username)
  }

  private fun parseObject(text: String): JsonObject {
    val element = try {
      Json.parseToJsonElement(text)
    } catch (failure: SerializationException) {
      throw MalformedKeyringRequest("keyring frame is not valid JSON: '$text' (${failure.message})", failure)
    }
    return element as? JsonObject
      ?: throw MalformedKeyringRequest("keyring frame is not a JSON object: '$text'")
  }

  private fun requiredString(node: JsonObject, name: String): String {
    val value = optionalString(node, name)
    if (value.isNullOrEmpty()) throw MalformedKeyringRequest("keyring frame has no '$name' string: '$node'")
    return value
  }

  private fun optionalString(node: JsonObject, name: String): String? {
    val primitive = node[name] as? JsonPrimitive
    val string = primitive?.takeIf { it.isString }
    return string?.content
  }

  private fun requiredBoolean(node: JsonObject, name: String): Boolean {
    val primitive = node[name] as? JsonPrimitive
    return primitive?.booleanOrNull
      ?: throw MalformedKeyringRequest("keyring frame has no '$name' boolean: '$node'")
  }
}
