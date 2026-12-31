package com.jupydroid.app.data.space

import java.io.InputStream
import java.io.OutputStream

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
    val text = SpaceKeyringJson.encodeRequest(request)
    SpaceKeyringFrames.write(output, text.toByteArray(Charsets.UTF_8))
  }

  fun readRequest(input: InputStream): SpaceKeyringRequest? {
    val text = SpaceKeyringFrames.read(input) ?: return null
    return SpaceKeyringJson.decodeRequest(text)
  }

  fun writeResponse(output: OutputStream, response: SpaceKeyringResponse) {
    val text = SpaceKeyringJson.encodeResponse(response)
    SpaceKeyringFrames.write(output, text.toByteArray(Charsets.UTF_8))
  }

  fun readResponse(input: InputStream): SpaceKeyringResponse? {
    val text = SpaceKeyringFrames.read(input) ?: return null
    return SpaceKeyringJson.decodeResponse(text)
  }
}
