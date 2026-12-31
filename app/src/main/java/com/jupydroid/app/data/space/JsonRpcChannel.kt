package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.LanguageServerException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration

/**
 * One framed JSON-RPC conversation over a pair of streams - the transport under
 * [StdioLanguageServer], and the same shape a `jupyter-lsp` websocket route would grow into.
 *
 * A single daemon reader drains every frame and routes it three ways, because LSP interleaves
 * them freely: `id` + `result`/`error` completes the pending request, `method` + no `id` is a
 * server notification (published on [notifications] - `publishDiagnostics` is what arrives
 * there), and `method` + `id` is a *server-to-client* request, answered `result: null`
 * so a `workspace/configuration` probe can never stall the reader awaiting a reply we owe.
 *
 * Writes serialize through one mutex - two frames may never interleave on the wire. A close
 * or a truncated frame ends the reader and fails every pending request with `EOFException`.
 */
internal class JsonRpcChannel(
  private val input: InputStream,
  private val output: OutputStream,
  private val log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
) : Closeable {
  private val write = Mutex()
  private val nextId = AtomicInteger(1)
  private val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()
  private val closed = AtomicBoolean(false)

  /**
   * Unbounded so a notification the reader routes before its consumer starts collecting waits
   * for it rather than being dropped - a `publishDiagnostics` right after the handshake would
   * otherwise vanish between the reader thread and the pump's subscription.
   */
  private val _notifications = Channel<JsonObject>(Channel.UNLIMITED)
  val notifications: Flow<JsonObject> = _notifications.receiveAsFlow()

  private val reader = thread(isDaemon = true, name = "jsonrpc-reader") { drain() }
  private val json = Json { ignoreUnknownKeys = true }

  /**
   * One `method` call and its `result`, correlated by a fresh id until a reply, [timeout], or
   * EOF. A timeout throws `TimeoutCancellationException`; a server error reply throws
   * `IllegalStateException`. Either way of walking away - the timeout, or the caller itself
   * cancelled (`rememberCellCompletions` cancels on the next keystroke) - owes the server
   * `$/cancelRequest`, the LSP cancellation convention.
   */
  suspend fun request(method: String, params: JsonObject, timeout: Duration = Duration.INFINITE): JsonObject {
    val id = nextId.getAndIncrement()
    val reply = CompletableDeferred<JsonObject>()
    pending[id] = reply
    try {
      send(rpcFrame(id, method, params))
      val body = withTimeout(timeout) { reply.await() }
      body["error"]?.let { throw refusalOf(method, it) }
      return body
    } catch (e: CancellationException) {
      // `TimeoutCancellationException` is a `CancellationException`, so this is both walks away
      // in one catch. `NonCancellable` because this block may already be running cancelled.
      cancelQuietly(id)
      throw e
    } finally {
      pending.remove(id)
    }
  }

  /**
   * `$/cancelRequest` for [id] without letting its own failure replace the one being walked away
   * from - whether a server honours it is its business, but a timed-out call owes it the courtesy.
   */
  private suspend fun cancelQuietly(id: Int) {
    val request = buildJsonObject { put("id", id) }
    withContext(NonCancellable) { runCatching { notify("$/cancelRequest", request) } }
  }

  /** A `method` with no `id` - LSP notifications like `initialized`, `didOpen`, `exit`. */
  suspend fun notify(method: String, params: JsonObject) = send(rpcFrame(null, method, params))

  /**
   * An `error` reply as the typed refusal - the server's own `code`/`message` carried on
   * [LanguageServerException] so a feature can toast what the server refused rather than
   * re-parse the frame.
   */
  private fun refusalOf(method: String, error: JsonElement): LanguageServerException {
    val errorObject = error as? JsonObject
    return LanguageServerException(
      method,
      errorObject?.get("code")?.jsonPrimitive?.intOrNull,
      errorObject?.get("message")?.jsonPrimitive?.contentOrNull,
    )
  }

  override fun close() {
    if (closed.getAndSet(true)) return
    runCatching { output.close() }
    runCatching { input.close() }
    _notifications.close()
    failPending(EOFException("language server closed"))
  }

  private suspend fun send(body: JsonObject) = write.withLock {
    LspFraming.writeFrame(output, body.toString())
  }

  private fun drain() {
    try {
      while (true) {
        route(LspFraming.readFrame(input) ?: break)
      }
    } catch (e: IOException) {
      log.failed("lsp.read", e)
    } catch (e: IllegalStateException) {
      // A truncated frame - `LspFraming` fails the check rather than hangs.
      log.failed("lsp.read", e)
    } finally {
      close()
    }
  }

  private fun route(body: String) {
    val msg = runCatching { json.parseToJsonElement(body).jsonObject }
      .getOrElse {
        log.failed("lsp.parse", it)
        return
      }
    val id = msg["id"]?.jsonPrimitive?.intOrNull
    if (id == null) {
      _notifications.trySend(msg)
      return
    }
    answerOrComplete(id, msg)
  }

  /** A reply to the request, a late reply to one already answered, or a request the client declines. */
  private fun answerOrComplete(id: Int, msg: JsonObject) {
    if (msg.containsKey("method")) return answerServerRequest(id)
    pending[id]?.complete(msg) ?: log.reached("lsp.late_reply", mapOf("id" to "$id"))
  }

  /**
   * Server-to-client requests get `result: null` - LSP lets a client decline anything it does
   * not implement, and silence would leave the server's own pending map stuck forever.
   */
  private fun answerServerRequest(id: Int) = runBlocking {
    send(
      buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", kotlinx.serialization.json.JsonNull)
      },
    )
  }

  private fun failPending(cause: Throwable) {
    pending.values.forEach { it.completeExceptionally(cause) }
    pending.clear()
  }
}

/**
 * The request object as the wire carries it - `2.0`, the id when there is one, the method, and its
 * params. File-level rather than a [JsonRpcChannel] member the way `LspWire`'s `textEditFrom` is:
 * detekt's `TooManyFunctions` asked, and it reads no channel state.
 */
private fun rpcFrame(id: Int?, method: String, parameters: JsonObject): JsonObject = buildJsonObject {
  put("jsonrpc", "2.0")
  id?.let { put("id", it) }
  put("method", method)
  put("params", parameters)
}
