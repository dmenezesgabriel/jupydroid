package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.LanguageCapabilities
import com.jupydroid.app.domain.port.LanguageCompletion
import com.jupydroid.app.domain.port.LanguageEdit
import com.jupydroid.app.domain.port.LanguageFormatOptions
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageLocation
import com.jupydroid.app.domain.port.LanguagePosition
import com.jupydroid.app.domain.port.LanguageRange
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.LanguageSignatureHelp
import com.jupydroid.app.domain.port.LanguageWorkspaceEdit
import com.jupydroid.app.domain.port.PublishDiagnostics
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import java.io.BufferedReader
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * `pylsp` - or any LSP server that speaks JSON-RPC over stdio - as a [LanguageServerPort].
 *
 * One process per [Space], started lazily on first use and stopped with it: [installSpace]
 * and [spawn] are the same provisioning seam [SpaceServer] takes, because a language
 * server has no business running on a device that cannot unpack the rootfs, and no business
 * starting at app launch - the port's own rule, and `completionsAt`'s: typing alone boots no
 * Python runtime. [spawn] is handed the Space it serves, so each process runs in that Space's
 * own environment and workspace rather than base's - see [startPylsp].
 *
 * The document protocol mirrors `connection.ts`: `didOpen`s before initialization has
 * finished are held by the startup lock and flush once the handshake lands; a change to a
 * never-opened uri opens it (`_sendChange`); changes carry the document's whole text and a
 * version that only ever counts up; shutdown is `shutdown` then `exit`. The frames' own
 * shapes live in [LspWire].
 */
/** A started server and the settings it is told once the handshake lands - one launch, two halves. */
class PylspStart(val process: Process, val settings: JsonObject = JsonObject(emptyMap()))

@Suppress("TooManyFunctions") // The port's surface, plus the one shutdown helper every stop shares.
class StdioLanguageServer(
  private val installSpace: suspend () -> InstalledSpace,
  /**
   * Starts the server for a Space and the notebook's kernel - in that Space's environment and its
   * own image - and answers the settings its handshake is owed.
   */
  private val spawn: suspend (Space, InstalledSpace, kernel: String?) -> PylspStart,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val requestTimeout: Duration = 30.seconds,
  private val shutdownGrace: Duration = 15.seconds,
  private val log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
) : LanguageServerPort {
  private val serverScope = CoroutineScope(SupervisorJob() + ioDispatcher)
  private val _diagnostics = MutableSharedFlow<PublishDiagnostics>(extraBufferCapacity = 64)

  override val diagnostics: SharedFlow<PublishDiagnostics> = _diagnostics

  /** What one server was last told about a document - the text lets a sync skip a no-change. */
  private data class SyncedDocument(val version: Int, val text: String)

  /** Which server a document belongs to: a Space and the kernel whose interpreter it resolves against. */
  private data class ServerKey(val spaceId: String, val kernel: String?)

  /** A document inside one Space - the identity an ask's kernel is looked up by. */
  private data class DocumentKey(val spaceId: String, val uri: String)

  /** A live server plus the document state only it may see - versions live with the process. */
  private inner class RunningServer(
    val process: Process,
    val channel: JsonRpcChannel,
    val capabilities: LanguageCapabilities,
    val documents: MutableMap<String, SyncedDocument>,
  ) {
    /** Serializes didOpen/didChange/didClose so a version never goes out twice. */
    val documentLock = Mutex()

    /**
     * `textDocument/publishDiagnostics` off this server's channel onto the port's stream - one
     * job per server, so a stopped server's notifications die with it rather than emit forever.
     */
    val diagnosticsPump: Job = serverScope.launch {
      channel.notifications.collect { frame ->
        LspNotifications.publishDiagnosticsFrom(frame)?.let { _diagnostics.emit(it) }
      }
    }

    /**
     * `didOpen` for a document this server has not heard of - called under [documentLock],
     * so a version never goes out twice. A change to a never-opened uri opens it, which is
     * the caller's check and this method's `in documents` guard together.
     */
    suspend fun open(uri: String, languageId: String, text: String) {
      if (uri in documents) return
      documents[uri] = SyncedDocument(version = 0, text = text)
      channel.notify("textDocument/didOpen", LspWire.didOpenParams(uri, languageId, text))
    }

    /** `didClose` for a document this server holds - a no-op when it never opened it. */
    suspend fun close(uri: String) {
      if (documents.remove(uri) == null) return
      channel.notify("textDocument/didClose", LspWire.didCloseParams(uri))
    }

    /** `shutdown` then `exit`, the grace, then a destroy for a process that would not go. */
    suspend fun shutDown() = withContext(ioDispatcher + NonCancellable) {
      requestShutdown()
      diagnosticsPump.cancel()
      channel.close()
      if (process.isAlive) process.destroy()
    }

    /** The `shutdown`/`exit` pair and the grace it gets, then the process is the caller's to destroy. */
    private suspend fun requestShutdown() {
      val emptyRequest = buildJsonObject {}
      withTimeoutOrNull(shutdownGrace) {
        runCatching { channel.request("shutdown", emptyRequest) }
        runCatching { channel.notify("exit", emptyRequest) }
        process.waitFor(shutdownGrace.inWholeMilliseconds, TimeUnit.MILLISECONDS)
      }
    }
  }

  override suspend fun capabilities(space: Space): LanguageCapabilities {
    val server = pool.serverFor(space, kernel = null)
    return server.capabilities
  }

  override suspend fun openDocument(space: Space, uri: String, languageId: String, text: String, kernel: String?) {
    pool.moveDocument(space, uri, kernel)
    val server = pool.serverFor(space, kernel)
    val lock = server.documentLock
    lock.withLock { server.open(uri, languageId, text) }
  }

  override suspend fun changeDocument(space: Space, uri: String, text: String, kernel: String?) {
    pool.moveDocument(space, uri, kernel)
    val server = pool.serverFor(space, kernel)
    val lock = server.documentLock
    lock.withLock {
      val synced = server.documents[uri]
      if (synced == null) {
        // `_sendChange`'s rule: a sync can never be the first frame a document hears.
        // pylsp speaks Python only, which is the language id an auto-open carries.
        server.open(uri, "python", text)
        return@withLock
      }
      // Every ask syncs first, so this is the hot path: the text the diagnostics watch already
      // sent goes out again unchanged, and pylsp re-analyzes the document it already has.
      if (synced.text == text) return@withLock
      // The whole-text change at a version that only counts up - `sendFullTextChange`'s shape.
      val version = synced.version + 1
      server.documents[uri] = SyncedDocument(version, text)
      server.channel.notify("textDocument/didChange", LspWire.didChangeParams(uri, version, text))
    }
  }

  override suspend fun closeDocument(space: Space, uri: String) {
    val kernel = pool.kernelOf(space, uri)
    pool.forgetDocument(space, uri)
    val server = pool.running(space.id, kernel) ?: return
    val lock = server.documentLock
    lock.withLock { server.close(uri) }
  }

  override suspend fun completion(space: Space, uri: String, position: LanguagePosition): List<LanguageCompletion> =
    positions.completion(space, uri, position)

  /** @see LanguageServerPort.hover */
  override suspend fun hover(space: Space, uri: String, position: LanguagePosition): LanguageHover? =
    positions.hover(space, uri, position)

  /** @see LanguageServerPort.signatureHelp */
  override suspend fun signatureHelp(space: Space, uri: String, position: LanguagePosition): LanguageSignatureHelp? =
    positions.signatureHelp(space, uri, position)

  /** @see LanguageServerPort.definition */
  override suspend fun definition(space: Space, uri: String, position: LanguagePosition): List<LanguageLocation> =
    positions.definition(space, uri, position)

  /** @see LanguageServerPort.rangeFormatting */
  override suspend fun rangeFormatting(
    space: Space,
    uri: String,
    range: LanguageRange,
    options: LanguageFormatOptions,
  ): List<LanguageEdit> = positions.rangeFormatting(space, uri, range, options)

  /** @see LanguageServerPort.rename */
  override suspend fun rename(
    space: Space,
    uri: String,
    position: LanguagePosition,
    newName: String,
  ): LanguageWorkspaceEdit = positions.rename(space, uri, position, newName)

  /**
   * The `TextDocumentPositionParams` asks - completion and hover share one wire shape:
   * params that name a document and a point in it, one request timeout, replies decoded at
   * the wire objects. An inner class rather than loose methods because it uses
   * [ServerPool.serverFor] and [requestTimeout], and a holder rather than the class's own scope so the
   * position-ask shape stays greppable in one place (signature help lands here too).
   */
  private val positions = PositionRequests()

  private inner class PositionRequests {
    suspend fun completion(space: Space, uri: String, position: LanguagePosition): List<LanguageCompletion> =
      LspCompletion.completionItems(
        request(pool.serverFor(space, pool.kernelOf(space, uri)), "textDocument/completion", uri, position)["result"],
      )

    /**
     * A server that never advertised `hoverProvider` is never asked - LSP's rule that an
     * undeclared capability is an unsupported one. The scripted default's `true` is pylsp's.
     */
    suspend fun hover(space: Space, uri: String, position: LanguagePosition): LanguageHover? {
      val server = pool.serverFor(space, pool.kernelOf(space, uri))
      if (!server.capabilities.hoverProvider) return null
      return LspMarkup.hoverFrom(request(server, "textDocument/hover", uri, position)["result"])
    }

    /**
     * `hover`'s gate one method later: a server that never advertised `signatureHelpProvider`
     * is never asked. The scripted default advertises the object form pylsp itself replies.
     */
    suspend fun signatureHelp(space: Space, uri: String, position: LanguagePosition): LanguageSignatureHelp? {
      val server = pool.serverFor(space, pool.kernelOf(space, uri))
      if (!server.capabilities.signatureHelpProvider) return null
      return LspSignatureHelp.signatureHelpFrom(request(server, "textDocument/signatureHelp", uri, position)["result"])
    }

    /**
     * The same gate one method further: a server that never advertised `definitionProvider`
     * is never asked. An empty list is "nothing defines this" - the miss a go-to-definition
     * surfaces as such.
     */
    suspend fun definition(space: Space, uri: String, position: LanguagePosition): List<LanguageLocation> {
      val server = pool.serverFor(space, pool.kernelOf(space, uri))
      if (!server.capabilities.definitionProvider) return emptyList()
      log.reached(
        "lsp.ask",
        mapOf("method" to "definition", "uri" to uri, "at" to "${position.line}:${position.character}"),
      )
      val locations = LspDefinition.locationsFrom(request(server, "textDocument/definition", uri, position)["result"])
      log.reached(
        "lsp.answer",
        mapOf("method" to "definition", "found" to "${locations.size}", "uris" to locations.joinToString { it.uri }),
      )
      return locations
    }

    /**
     * The same gate one method further: `documentRangeFormattingProvider` absent is an ask
     * never sent. `options` is the params' required field - the editor's own indentation
     * setting, which the shipped pylsp's autopep8 plugin accepts and ignores (its config
     * comes from `pylsp.plugins.pycodestyle.*`, not this object); a spec-conforming server
     * would honour it, and the spec leaves no way to ask without it.
     */
    suspend fun rangeFormatting(
      space: Space,
      uri: String,
      range: LanguageRange,
      options: LanguageFormatOptions,
    ): List<LanguageEdit> {
      val server = pool.serverFor(space, pool.kernelOf(space, uri))
      if (!server.capabilities.documentRangeFormattingProvider) return emptyList()
      log.reached("lsp.ask", mapOf("method" to "rangeFormatting", "uri" to uri))
      val edits =
        LspFormatting.editsFrom(
          request(server, "textDocument/rangeFormatting", LspWire.rangeFormattingParams(uri, range, options))["result"],
        )
      log.reached("lsp.answer", mapOf("method" to "rangeFormatting", "edits" to "${edits.size}"))
      return edits
    }

    /**
     * The same gate one method further: `renameProvider` absent is an ask never sent. The
     * `RenameParams` extend the position params with `newName`, so this one does not share
     * the [request] convenience that only takes a position.
     */
    suspend fun rename(space: Space, uri: String, position: LanguagePosition, newName: String): LanguageWorkspaceEdit {
      val server = pool.serverFor(space, pool.kernelOf(space, uri))
      if (!server.capabilities.renameProvider) return LanguageWorkspaceEdit(emptyMap())
      log.reached(
        "lsp.ask",
        mapOf("method" to "rename", "uri" to uri, "at" to "${position.line}:${position.character}"),
      )
      val edit = LspRename.workspaceEditFrom(
        request(server, "textDocument/rename", LspWire.renameParams(uri, position, newName))["result"],
      )
      log.reached(
        "lsp.answer",
        mapOf(
          "method" to "rename",
          "uris" to edit.changes.keys.joinToString(),
          "edits" to "${edit.changes.values.sumOf { it.size }}",
        ),
      )
      return edit
    }

    /** One `TextDocumentPositionParams` request - the params every point-in-document method shares. */
    private suspend fun request(
      server: RunningServer,
      method: String,
      uri: String,
      position: LanguagePosition,
    ): JsonObject = request(server, method, LspWire.positionParams(uri, position))

    private suspend fun request(server: RunningServer, method: String, params: JsonObject): JsonObject = try {
      server.channel.request(method, params, requestTimeout)
    } catch (e: TimeoutCancellationException) {
      throw IllegalStateException("$method returned no reply within $requestTimeout", e)
    }
  }

  /** @see LanguageServerPort.stop */
  override suspend fun stop(space: Space) {
    val ended = pool.removeSpace(space.id)
    ended.forEach { server -> shutDown(space.id, server) }
  }

  override suspend fun stopAll() {
    val ended = pool.removeAll()
    ended.forEach { (spaceId, server) -> shutDown(spaceId, server) }
  }

  /** One server ended: the log line every stop shares, and the port's graceful shutdown. */
  private suspend fun shutDown(spaceId: String, server: RunningServer) {
    log.reached("lsp.stop", mapOf("space" to spaceId))
    server.shutDown()
  }

  /**
   * The running servers, one per (Space, kernel) - the spawn/handshake/register half of the
   * lifecycle, an inner class for the reason [PositionRequests] is one: it uses the class's own
   * [installSpace]/[spawn]/[requestTimeout], and a named holder keeps the "which process does a
   * document have" logic greppable in one place.
   */
  private val pool = ServerPool()

  private inner class ServerPool {
    private val startup = Mutex()
    private val servers = mutableMapOf<ServerKey, RunningServer>()

    /**
     * Which kernel's server each document was last synced to. An ask about a uri finds its server
     * through this, so a notebook on one kernel never reaches another kernel's interpreter.
     */
    private val documentKernels = mutableMapOf<DocumentKey, String?>()

    /**
     * The running server for [space] and [kernel], starting one if needed - inside [startup], so a
     * call made while the handshake is still in flight queues behind it exactly like the
     * reference's `sendOpenWhenReady`, and a dead process respawns on the next call rather than in
     * the background.
     */
    suspend fun serverFor(space: Space, kernel: String?): RunningServer = startup.withLock {
      val key = ServerKey(space.id, kernel)
      val alive = runningOrNull(key)
      if (alive != null) return@withLock alive
      val dead = servers.remove(key)
      if (dead != null) discard(dead)
      startServer(space, kernel)
    }

    /** [key]'s server while its process lives, or null - a dead one is removed by the caller. */
    private fun runningOrNull(key: ServerKey): RunningServer? {
      val server = servers[key] ?: return null
      return server.takeIf { it.process.isAlive }
    }

    /** A dead server's channel and process are already gone; closing them costs nothing. */
    private fun discard(server: RunningServer) {
      val pump = server.diagnosticsPump
      pump.cancel()
      val channel = server.channel
      channel.close()
      val process = server.process
      process.destroy()
    }

    /** The server the document at [uri] was synced to - null before its first sync, the default's. */
    suspend fun kernelOf(space: Space, uri: String): String? =
      startup.withLock { documentKernels[DocumentKey(space.id, uri)] }

    /** [spaceId]'s running server for [kernel], or null - never starts one. */
    suspend fun running(spaceId: String, kernel: String?): RunningServer? =
      startup.withLock { servers[ServerKey(spaceId, kernel)] }

    /**
     * Binds [uri] to [kernel] and closes it on the server it was bound to before when the kernel
     * changed. Two servers publishing for one uri would double every mark, and the old server
     * would keep answering at the old environment, so a kernel change is a move, not an add.
     */
    suspend fun moveDocument(space: Space, uri: String, kernel: String?) {
      val key = DocumentKey(space.id, uri)
      val previous = startup.withLock { documentKernels.put(key, kernel) }
      if (previous == null || previous == kernel) return
      val old = startup.withLock { servers[ServerKey(space.id, previous)] } ?: return
      val lock = old.documentLock
      lock.withLock { old.close(uri) }
    }

    /** Forgets a document's binding - a rename's orphan and the port's own `didClose`. */
    suspend fun forgetDocument(space: Space, uri: String) {
      startup.withLock { documentKernels.remove(DocumentKey(space.id, uri)) }
    }

    /**
     * Every server out of the map without a shutdown - the caller owns the graceful
     * `shutdown`/`exit` pair. Under the one lock, so no handshake lands between two removes.
     */
    suspend fun removeAll(): List<Pair<String, RunningServer>> = startup.withLock {
      documentKernels.clear()
      val ended = servers.map { (key, server) -> key.spaceId to server }
      servers.clear()
      ended
    }

    /**
     * One Space's servers - every interpreter it has a document on - out of the map, without a
     * shutdown; the caller owns the graceful pair. Under the one lock, so a handshake cannot land
     * between the remove and the caller's shutdown.
     */
    suspend fun removeSpace(spaceId: String): List<RunningServer> = startup.withLock {
      val documents = documentKernels.keys
      documents.removeAll { it.spaceId == spaceId }
      val matching = servers.filterKeys { it.spaceId == spaceId }
      val values = matching.values
      val ended = values.toList()
      val keys = servers.keys
      keys.removeAll { it.spaceId == spaceId }
      ended
    }

    /**
     * Spawns, handshakes and registers a fresh server for [space] and [kernel] - called under
     * [startup]'s lock, so at most one handshake per (Space, kernel) is ever in flight. A failed
     * handshake leaves no half-open channel and no interpreter running. **Non-cancellable**: a
     * caller cancelled mid-handshake - the diagnostics watch's `collectLatest` cancels its previous
     * sync on every state change - waits for the one start to register instead of abandoning a
     * spawned interpreter and letting the next sync start a second.
     */
    private suspend fun startServer(space: Space, kernel: String?): RunningServer =
      withContext(NonCancellable) { spawnAndRegister(space, kernel) }

    /** The spawn, handshake and register, under [startServer]'s non-cancellable context. */
    private suspend fun spawnAndRegister(space: Space, kernel: String?): RunningServer {
      val installed = installSpace()
      // Starting a process and provisioning its dirs both block on the filesystem.
      val start = withContext(ioDispatcher) { spawn(space, installed, kernel) }
      val process = start.process
      val started = mapOf("space" to space.id, "rootfs" to "${installed.version}", "kernel" to kernel.orEmpty())
      log.reached("lsp.start", started)
      val channel = JsonRpcChannel(process.inputStream, process.outputStream, log)
      return runCatching {
        val reply = channel.request("initialize", LspWire.initializeParams(), requestTimeout)
        RunningServer(process, channel, LspWire.capabilitiesFrom(reply["result"]), mutableMapOf()).also {
          register(space, kernel, start.settings, it)
        }
      }.getOrElse {
        channel.close()
        process.destroy()
        throw it
      }
    }

    /** A handshaken server in the map, its settings sent, stderr drained and its readiness announced. */
    private suspend fun register(space: Space, kernel: String?, settings: JsonObject, server: RunningServer) {
      val channel = server.channel
      channel.notify("initialized", buildJsonObject {})
      if (settings.isNotEmpty()) {
        channel.notify("workspace/didChangeConfiguration", buildJsonObject { put("settings", settings) })
        log.reached("lsp.settings", mapOf("space" to space.id, "kernel" to kernel.orEmpty()))
      }
      val process = server.process
      drainStderr(process.errorStream, log)
      servers[ServerKey(space.id, kernel)] = server
    }
  }
}

/**
 * `pylsp` for one Space: the console script the Space's own image ships, run under proot in the
 * Space's environment ([runtime]) and workspace, so what it writes and imports is that Space's.
 *
 * [SpaceDirs.ensure] runs first, as in `JupyterServerLauncher.start`: a Space that was never
 * launched holds only `config.json`, and the workspace must exist before a process starts in it.
 * The script must run through `execProcessBuilder`, not `processBuilder` - see
 * [SpaceRuntime.execProcessBuilder].
 *
 * [pylspSettings] is read here, beside the spec the process is started from, so the notebook's
 * interpreter and rules travel with the one launch that serves it.
 *
 * ```
 * startPylsp(spaceRuntime(context, space), spaceDirs(context, space), kernel = "python3")
 * ```
 */
internal fun startPylsp(runtime: SpaceRuntime, dirs: SpaceDirs, kernel: String? = null): PylspStart {
  dirs.ensure()
  val settings = pylspSettings(dirs, kernel, runtime.environment())
  return PylspStart(runtime.execProcessBuilder(listOf(SPACE_PYLSP)).start(), settings)
}

/**
 * stderr drains on its own daemon - a server's log may never occupy the protocol stream,
 * and an undrained pipe buffer is a deadlock a `window/logMessage` flood could cause.
 */
private fun drainStderr(stderr: InputStream, log: SpaceLifecycleLog) = thread(isDaemon = true, name = "lsp-stderr") {
  BufferedReader(stderr.reader()).forEachLine { log.reached("lsp.stderr", mapOf("line" to it)) }
}
