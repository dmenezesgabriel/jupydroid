package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.LanguagePosition
import com.jupydroid.app.domain.port.LanguageRange
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal val INITIALIZE_RESULT = buildJsonObject {
  putJsonObject("capabilities") {
    put("completionProvider", true)
    put("hoverProvider", true)
    put("definitionProvider", true)
    // pylsp's own reply: a plain `true`, measured off the shipped server.
    put("documentRangeFormattingProvider", true)
    put("renameProvider", true)
    // pylsp's real reply: an options object, not a boolean - `["(", ",", "="]` measured.
    putJsonObject("signatureHelpProvider") {
      putJsonArray("triggerCharacters") {
        add("(")
        add(",")
        add("=")
      }
    }
    putJsonObject("textDocumentSync") {
      put("openClose", true)
      put("change", 2)
    }
  }
  putJsonObject("serverInfo") {
    put("name", "scripted")
    put("version", "0.1")
  }
}

/** The canned replies a [ScriptedLanguageServer] gives, replaceable per test. */
internal data class ScriptedLanguageReplies(
  /** What `textDocument/completion` replies carry; tests set their own when they need to. */
  var completionItems: JsonElement = DEFAULT_COMPLETION_ITEMS,
  /** What `textDocument/hover` replies carry - the whole `result`, so a test can send null. */
  var hoverResult: JsonElement = DEFAULT_HOVER,

  /** What `textDocument/signatureHelp` replies carry - the whole `result`, null sendable. */
  var signatureHelpResult: JsonElement = DEFAULT_SIGNATURE_HELP,

  /**
   * What `textDocument/definition` replies carry - the whole `result`, so a test can send
   * `[]`, `null` or a foreign-uri `Location`. Null (the default) answers the probe's shape at
   * the asked uri: one `Location` naming `compute_total`'s own `range`.
   */
  var definitionResult: JsonElement? = null,

  /**
   * What `textDocument/rangeFormatting` replies carry - the whole `result`, so a test can
   * send `[]`, `null`, or autopep8's own whole-document `TextEdit`. The empty array default
   * is a real answer: "already formatted".
   */
  var formattingResult: JsonElement = buildJsonArray {},

  /**
   * What `textDocument/rename` replies carry - the whole `result`, so a test can send `null`,
   * an empty `documentChanges`, or a `changes` map. Null (the default) answers the probe's
   * shape at the asked uri: one `TextDocumentEdit` whose whole-document `TextEdit` rewrites
   * `compute_total` to the `newName` the params asked for.
   */
  var renameResult: JsonElement? = null,

  /** Per-method `error` replies - a request listed there answers `error` instead of `result`. */
  val errors: MutableMap<String, JsonObject> = mutableMapOf(),

  /** The `initialize` reply, replaceable for capability-gate tests (defaults advertise pylsp's). */
  var initializeResult: JsonElement = INITIALIZE_RESULT,
)

/**
 * A named fake [Process] that speaks Content-Length-framed JSON-RPC over real piped streams,
 * so [StdioLanguageServer] is exercised against actual byte I/O - not a stubbed channel - in a
 * plain JVM test. Everything the client sent lands in [received], in wire order, for a test to
 * assert on (`didOpen` before `didChange`, versions that count up, `exit` after `shutdown`).
 *
 * Canned replies are minimal-but-real: `initialize` answers a capability set, `completion`
 * answers [ScriptedLanguageReplies.completionItems], `shutdown` answers null, and `exit` closes the
 * server's end the way pylsp does - a read on its stdout then sees a clean EOF.
 */
internal class ScriptedLanguageServer(private val replies: ScriptedLanguageReplies = ScriptedLanguageReplies()) :
  Process() {
  var completionItems: JsonElement
    get() = replies.completionItems
    set(value) {
      replies.completionItems = value
    }
  var hoverResult: JsonElement
    get() = replies.hoverResult
    set(value) {
      replies.hoverResult = value
    }
  var signatureHelpResult: JsonElement
    get() = replies.signatureHelpResult
    set(value) {
      replies.signatureHelpResult = value
    }
  var definitionResult: JsonElement?
    get() = replies.definitionResult
    set(value) {
      replies.definitionResult = value
    }
  var formattingResult: JsonElement
    get() = replies.formattingResult
    set(value) {
      replies.formattingResult = value
    }
  var renameResult: JsonElement?
    get() = replies.renameResult
    set(value) {
      replies.renameResult = value
    }
  val errors: MutableMap<String, JsonObject> get() = replies.errors
  var initializeResult: JsonElement
    get() = replies.initializeResult
    set(value) {
      replies.initializeResult = value
    }

  /** Every frame the client sent, in arrival order - requests and notifications alike. */
  val received: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())

  /** A notification to emit just before each response - proves interleaving corrupts nothing. */
  var notificationBeforeReply: JsonObject? = null

  /** Methods that get no reply - a hanging server, for timeout tests. */
  val hangsOn = mutableSetOf<String>()

  /** How long each request waits before its reply - a start a test can catch mid-flight. */
  var replyDelayMs: Long = 0

  /** A server-to-client request to send right after `initialize` replies (id `server-1`). */
  var serverRequestAfterInitialize: JsonObject? = null

  val initializeCount: Int get() = synchronized(received) { received.count { it.method == "initialize" } }

  private val clientWrites = PipedOutputStream()
  private val serverReads = PipedInputStream(clientWrites)
  private val serverWrites = PipedOutputStream()
  private val clientReads = PipedInputStream(serverWrites)
  private val exits = CountDownLatch(1)
  private val json = Json { ignoreUnknownKeys = true }

  private val server = thread(isDaemon = true, name = "scripted-lsp") { serve() }

  override fun getOutputStream() = clientWrites
  override fun getInputStream() = clientReads
  override fun getErrorStream(): InputStream = ByteArrayInputStream(byteArrayOf())
  override fun waitFor(): Int {
    exits.await()
    return 0
  }
  override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = exits.await(timeout, unit)
  override fun exitValue(): Int {
    if (exits.count == 0L) return 0
    throw IllegalThreadStateException("still running")
  }
  override fun destroy() {
    runCatching { clientWrites.close() }
    runCatching { serverWrites.close() }
    exits.countDown()
  }

  /** Frames the client sent for one [method] - `didOpen`s, `didChange`s - in order. */
  fun sent(method: String): List<JsonObject> = synchronized(received) {
    received.filter { it.method == method }
  }

  /** Everything the client sent so far - iterating [received] itself needs this lock's copy. */
  fun snapshot(): List<JsonObject> = synchronized(received) { received.toList() }

  /** A server-pushed notification, the way `publishDiagnostics` arrives unasked. */
  fun pushNotification(notification: JsonObject) = emit(notification)

  private fun serve() {
    try {
      while (true) {
        val body = LspFraming.readFrame(serverReads) ?: break
        val msg = json.parseToJsonElement(body).jsonObject
        received += msg
        respond(msg)
      }
    } catch (_: Exception) {
      // A closed pipe is how destroy() arrives.
    } finally {
      exits.countDown()
    }
  }

  private fun respond(msg: JsonObject) {
    val method = msg.method ?: return
    val id = msg["id"]
    if (id != null && method in hangsOn) return
    if (id != null && replyDelayMs > 0) Thread.sleep(replyDelayMs)
    when {
      id != null && method in errors -> replyError(id, errors.getValue(method))
      method == "initialize" -> onInitialize(id)
      method in DOCUMENT_ASK_METHODS -> onDocumentAsk(method, id, msg)
      method == "shutdown" -> reply(id, JsonNull)
      method == "exit" -> destroy()
      id != null -> reply(id, JsonNull)
    }
  }

  private fun onInitialize(id: JsonElement?) {
    emitNotification()
    reply(id, initializeResult)
    serverRequestAfterInitialize?.let { emit(it) }
  }

  private fun onDocumentAsk(method: String, id: JsonElement?, msg: JsonObject) {
    emitNotification()
    var result: JsonElement? = null
    when (method) {
      "textDocument/hover" -> result = hoverResult
      "textDocument/signatureHelp" -> result = signatureHelpResult
      "textDocument/definition" -> result = definitionResult ?: defaultDefinition(uriOf(msg))
      "textDocument/rangeFormatting" -> result = formattingResult
      "textDocument/rename" -> result = renameResult ?: defaultRename(uriOf(msg), newNameOf(msg))
    }
    reply(id, result ?: completionResult())
  }

  /** The uri a `TextDocumentPositionParams` names - where the canned `Location` should point. */
  private fun uriOf(msg: JsonObject): String = ((msg["params"] as? JsonObject)?.get("textDocument") as? JsonObject)
    ?.get("uri")?.jsonPrimitive?.content ?: "file:///scripted.py"

  /** The `newName` a `RenameParams` carries - what the canned rename should write. */
  private fun newNameOf(msg: JsonObject): String = (msg["params"] as? JsonObject)
    ?.get("newName")?.jsonPrimitive?.content ?: "renamed"

  private fun replyError(id: JsonElement?, error: JsonObject) {
    if (id == null) return
    emit(
      buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("error", error)
      },
    )
  }

  /** The `{isIncomplete, items}` CompletionList shape pylsp itself answers with. */
  private fun completionResult() = buildJsonObject {
    put("isIncomplete", false)
    put("items", completionItems)
  }

  private fun reply(id: JsonElement?, result: JsonElement) {
    if (id == null) return
    emit(
      buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("result", result)
      },
    )
  }

  private fun emitNotification() {
    notificationBeforeReply?.let(::emit)
  }

  private fun emit(msg: JsonObject) {
    runCatching { LspFraming.writeFrame(serverWrites, msg.toString()) }
  }

  private val JsonObject.method: String? get() = this["method"]?.jsonPrimitive?.content

  private companion object {
    /** The `TextDocumentPositionParams`-shaped requests a canned result answers. */
    val DOCUMENT_ASK_METHODS = setOf(
      "textDocument/completion",
      "textDocument/hover",
      "textDocument/signatureHelp",
      "textDocument/definition",
      "textDocument/rangeFormatting",
      "textDocument/rename",
    )
  }
}

/**
 * An `initialize` reply that advertises only [declared] capabilities - what an
 * undeclared-provider test needs, without the default set answering the gate.
 */
internal fun initializeReply(vararg declared: Pair<String, JsonElement>): JsonObject = buildJsonObject {
  put("capabilities", JsonObject(declared.toMap()))
}

/** A server-pushed notification frame, the shape `notificationBeforeReply` and a push carry. */
internal fun notificationFrame(method: String, payload: JsonObject = JsonObject(emptyMap())): JsonObject =
  buildJsonObject {
    put("jsonrpc", "2.0")
    put("method", method)
    put("params", payload)
  }

/** A server-to-client request frame - [id] is what the client answers. */
internal fun requestFrame(id: Int, method: String, payload: JsonObject = JsonObject(emptyMap())): JsonObject =
  buildJsonObject {
    put("jsonrpc", "2.0")
    put("id", id)
    put("method", method)
    put("params", payload)
  }

/** A `WorkspaceEdit` reply carrying [entries] - `documentChanges`, `changes`, or both. */
internal fun workspaceEditJson(vararg entries: Pair<String, JsonElement>): JsonObject = buildJsonObject {
  entries.forEach { (name, value) -> put(name, value) }
}

/** The legacy `changes` map: `{uri: TextEdit[]}`. */
internal fun changesJson(uri: String, edits: JsonArray): JsonObject = buildJsonObject { put(uri, edits) }

/** One `Location`, a document uri and the span it names. */
internal fun locationJson(uri: String, range: LanguageRange): JsonObject = buildJsonObject {
  put("uri", uri)
  put("range", rangeJson(range))
}

/** An LSP `Range` as the wire states it: two positions. */
internal fun rangeJson(range: LanguageRange): JsonObject = buildJsonObject {
  put("start", positionJson(range.start))
  put("end", positionJson(range.end))
}

/** One `TextEdit`: [newText] replacing [range]. */
internal fun textEditJson(range: LanguageRange, newText: String): JsonObject = buildJsonObject {
  put("range", rangeJson(range))
  put("newText", newText)
}

/** One `TextDocumentEdit`: the document handle and the edits applied to it. */
internal fun textDocumentEditJson(uri: String, edit: JsonObject, version: Int? = 0): JsonObject = buildJsonObject {
  put("textDocument", documentHandleJson(uri, version))
  put("edits", JsonArray(listOf(edit)))
}

/** A `{uri, version}` document handle; [version] absent is what pylsp omits on some replies. */
private fun documentHandleJson(uri: String, version: Int?): JsonObject {
  val fields: MutableMap<String, JsonElement> = mutableMapOf("uri" to JsonPrimitive(uri))
  version?.let { fields["version"] = JsonPrimitive(it) }
  return JsonObject(fields)
}

private fun positionJson(position: LanguagePosition): JsonObject = buildJsonObject {
  put("line", position.line)
  put("character", position.character)
}

/**
 * The `textDocument/definition` payload `LspSurfaceProbeTest` measured off real `pylsp`: a
 * `Location[]` of one entry, `uri` the asked document's own, `range` naming `compute_total`'s
 * definition span (`{4,4}`-`{4,17}`).
 */
internal fun defaultDefinition(uri: String): JsonArray = JsonArray(listOf(locationJson(uri, DEFINITION_RANGE)))

/**
 * The `textDocument/rename` payload `LspSurfaceProbeTest` measured off real `pylsp`:
 * `documentChanges` of one `TextDocumentEdit` per document,
 * its `edits` a single whole-document `TextEdit` covering (0,0) to past the last line. Here
 * the document is three lines and the rewrite is `compute_total` becoming [newName].
 */
internal fun defaultRename(uri: String, newName: String): JsonObject {
  val edit = textDocumentEditJson(uri, textEditJson(RENAMED_DOCUMENT, renamedDocument(newName)))
  return workspaceEditJson("documentChanges" to JsonArray(listOf(edit)))
}

private val DEFINITION_RANGE = LanguageRange(LanguagePosition(4, 4), LanguagePosition(4, 17))
private val RENAMED_DOCUMENT = LanguageRange(LanguagePosition(0, 0), LanguagePosition(4, 0))

private fun renamedDocument(newName: String) =
  "def $newName(items):\n    return sum(items)\n\ntotal = $newName([1, 2])\n"

/** A realistic `textDocument/hover` payload: markdown `MarkupContent` and the range it covers. */
internal val DEFAULT_HOVER: JsonObject = buildJsonObject {
  putJsonObject("contents") {
    put("kind", "markdown")
    put("value", "```python\ncompute_total(values)\n```\n\nSum the values.")
  }
  putJsonObject("range") {
    putJsonObject("start") {
      put("line", 1)
      put("character", 0)
    }
    putJsonObject("end") {
      put("line", 1)
      put("character", 13)
    }
  }
}

/**
 * The `textDocument/signatureHelp` payload `LspSurfaceProbeTest` measured off real `pylsp`:
 * one signature, string param labels, both actives 0.
 */
internal val DEFAULT_SIGNATURE_HELP: JsonObject = buildJsonObject {
  putJsonArray("signatures") {
    addJsonObject {
      put("label", "join(path: LiteralString, /, *paths: LiteralString) -> LiteralString")
      putJsonObject("documentation") {
        put("kind", "markdown")
        put("value", "")
      }
      putJsonArray("parameters") {
        addJsonObject {
          put("label", "path")
          putJsonObject("documentation") {
            put("kind", "markdown")
            put("value", "")
          }
        }
        addJsonObject {
          put("label", "paths")
          putJsonObject("documentation") {
            put("kind", "markdown")
            put("value", "")
          }
        }
      }
    }
  }
  put("activeSignature", 0)
  put("activeParameter", 0)
}

/** A realistic `textDocument/completion` payload: a plain item and one carrying a `textEdit`. */
internal val DEFAULT_COMPLETION_ITEMS: JsonArray = buildJsonArray {
  add(
    buildJsonObject {
      put("label", "print")
      put("insertText", "print")
      put("kind", 3)
      put("sortText", "aprint")
      put("detail", "built-in function")
    },
  )
  add(
    buildJsonObject {
      put("label", "os.path.join")
      putJsonObject("textEdit") {
        putJsonObject("range") {
          putJsonObject("start") {
            put("line", 0)
            put("character", 3)
          }
          putJsonObject("end") {
            put("line", 0)
            put("character", 9)
          }
        }
        put("newText", "path.join")
      }
    },
  )
}
