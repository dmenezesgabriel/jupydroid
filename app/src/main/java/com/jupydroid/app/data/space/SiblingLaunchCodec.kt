package com.jupydroid.app.data.space

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * What a client asks the sibling-spawn socket to run: the argv it was invoked with as
 * `PD_PROOT_BIN` (proot options + guest command), its own process [cwd] so a relative
 * `--rootfs=.` resolves where *it* stood, the environment it exported for the guest, and whether
 * a pty slave fd follows out of band.
 *
 * Paths in [argv] and [cwd] are named **inside the Space root**, exactly as the client saw them;
 * host translation is `SiblingProotTranslation`'s job, not the wire's.
 */
data class SiblingSpawnRequest(val argv: List<String>, val cwd: String, val env: Map<String, String>, val pty: Boolean)

/**
 * One framed message on a spawn session. `[type u8][length u32be][payload]` on the wire; the
 * client-to-service kinds never travel the other way.
 *
 * Stdin and the two output kinds carry raw bytes; [StdinEof] is the zero-payload close, [Signal]
 * a `u32` signo in the client's (same) kernel numbering, [Exited] a `u32` exit status.
 */
sealed interface SiblingFrame {
  class Stdin(val bytes: ByteArray) : SiblingFrame
  data object StdinEof : SiblingFrame
  data class Signal(val signo: Int) : SiblingFrame
  class Stdout(val bytes: ByteArray) : SiblingFrame
  class Stderr(val bytes: ByteArray) : SiblingFrame
  data class Exited(val exitCode: Int) : SiblingFrame
}

/** A header that is not a well-formed [SiblingSpawnRequest] - the session answers it, never crashes. */
class MalformedSpawnRequest(message: String) : Exception(message)

/**
 * The wire half of the sibling-spawn socket, symmetric for both ends: the service reads a
 * request then writes frames; the shim does the mirror image - so [writeRequest] exists for the
 * device tests that stand in as the client.
 *
 * Request header: `u32be` byte length + one UTF-8 JSON object
 * `{"argv":[...],"cwd":"…","env":{…},"pty":false}`. Data phase: [SiblingFrame]s.
 */
object SiblingLaunchCodec {

  /**
   * A frame body is bounded before it is allocated. The request header already is
   * ([MAX_REQUEST_BYTES]); without the same guard a peer that announces a huge frame makes the
   * reader allocate it before `pumpFramesIn` can read the peer as one that walked away.
   * `aFrameLengthPastTheCapIsRefusedBeforeItIsAllocated` holds it.
   */
  internal const val MAX_FRAME_BYTES = 16 shl 20

  fun writeRequest(out: OutputStream, request: SiblingSpawnRequest) {
    val json = buildJsonObject {
      put("argv", buildJsonArray { request.argv.forEach { add(it) } })
      put("cwd", request.cwd)
      putJsonObject("env") { request.env.forEach { (k, v) -> put(k, v) } }
      put("pty", request.pty)
    }.toString().toByteArray(Charsets.UTF_8)
    out.writeLength(json.size)
    out.write(json)
    out.flush()
  }

  fun readRequest(input: InputStream): SiblingSpawnRequest {
    val bytes = input.readLengthPrefixed() ?: throw MalformedSpawnRequest("the client closed before sending a request")
    return request(String(bytes, Charsets.UTF_8))
  }

  fun writeFrame(out: OutputStream, frame: SiblingFrame) {
    val (type, payload) = when (frame) {
      is SiblingFrame.Stdin -> TYPE_STDIN to frame.bytes
      SiblingFrame.StdinEof -> TYPE_STDIN_EOF to byteArrayOf()
      is SiblingFrame.Signal -> TYPE_SIGNAL to int(frame.signo)
      is SiblingFrame.Stdout -> TYPE_STDOUT to frame.bytes
      is SiblingFrame.Stderr -> TYPE_STDERR to frame.bytes
      is SiblingFrame.Exited -> TYPE_EXITED to int(frame.exitCode)
    }
    out.write(type)
    out.writeLength(payload.size)
    out.write(payload)
    out.flush()
  }

  /** The next frame, or null on a clean close - a client that walked away mid-session reads as EOF. */
  fun readFrame(input: InputStream): SiblingFrame? {
    val data = DataInputStream(input)
    val type = runCatching { data.readUnsignedByte() }.getOrElse { return null }
    val size = data.readInt()
    if (size < 0 || size > MAX_FRAME_BYTES) {
      throw MalformedSpawnRequest("frame length $size is not within 0..$MAX_FRAME_BYTES bytes")
    }
    val payload = ByteArray(size).also { data.readFully(it) }
    val reader = FRAME_READERS[type]
      ?: throw MalformedSpawnRequest("frame type $type is not a frame the service speaks")
    return reader(payload)
  }

  /** One reader per frame byte this codec speaks; a byte with no row is refused above. */
  private val FRAME_READERS: Map<Int, (ByteArray) -> SiblingFrame> = mapOf(
    TYPE_STDIN to { payload -> SiblingFrame.Stdin(payload) },
    TYPE_STDIN_EOF to { _ -> SiblingFrame.StdinEof },
    TYPE_SIGNAL to { payload -> SiblingFrame.Signal(intOf(payload)) },
    TYPE_STDOUT to { payload -> SiblingFrame.Stdout(payload) },
    TYPE_STDERR to { payload -> SiblingFrame.Stderr(payload) },
    TYPE_EXITED to { payload -> SiblingFrame.Exited(intOf(payload)) },
  )

  private fun request(text: String): SiblingSpawnRequest {
    val json = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject
      ?: throw MalformedSpawnRequest("request header is not a JSON object: '$text'")
    val argv = (json["argv"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
    val cwd = (json["cwd"] as? JsonPrimitive)?.contentOrNull
    if (argv == null || argv.any { it == null } || cwd == null) {
      throw MalformedSpawnRequest("request header has no ${missingField(argv)}: '$text'")
    }
    val env = runCatching { (json["env"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content } }
      .getOrNull() ?: emptyMap()
    val pty = (json["pty"] as? JsonPrimitive)?.booleanOrNull ?: false
    return SiblingSpawnRequest(argv = argv.filterNotNull(), cwd = cwd, env = env, pty = pty)
  }

  /** Whichever field failed the request check - argv wins, since it is checked first. */
  private fun missingField(argv: List<String?>?): String {
    if (argv == null || argv.any { it == null }) return "'argv' array"
    return "'cwd' string"
  }

  private fun InputStream.readLengthPrefixed(): ByteArray? {
    val data = DataInputStream(this)
    val size = runCatching { data.readInt() }.getOrElse { return null }
    if (size < 0 || size > MAX_REQUEST_BYTES) {
      throw MalformedSpawnRequest("request header size $size is not within $MAX_REQUEST_BYTES bytes")
    }
    return runCatching { ByteArray(size).also { data.readFully(it) } }
      .getOrElse { throw MalformedSpawnRequest("the client closed $size bytes into its request") }
  }

  private fun OutputStream.writeLength(size: Int) = write(int(size))

  private fun int(value: Int): ByteArray = ByteBuffer.allocate(Int.SIZE_BYTES).putInt(value).array()

  private fun intOf(payload: ByteArray): Int = ByteBuffer.wrap(payload).int

  /** An env block is the header's size driver; a megabyte bounds it without bounding a sane request. */
  private const val MAX_REQUEST_BYTES = 1 shl 20

  private const val TYPE_STDIN = 1
  private const val TYPE_STDIN_EOF = 2
  private const val TYPE_STDOUT = 3
  private const val TYPE_STDERR = 4
  private const val TYPE_EXITED = 5
  private const val TYPE_SIGNAL = 6
}
