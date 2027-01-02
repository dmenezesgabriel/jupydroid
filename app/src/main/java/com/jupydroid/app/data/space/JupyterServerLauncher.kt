package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.ErrorLogCaps
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.port.ServerConnection
import com.jupydroid.app.domain.port.ServerLauncher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * Runs stock `jupyter_server` out of a Space, on loopback.
 *
 * Bound to 127.0.0.1 with an ephemeral port: loopback keeps the server inside this
 * app's sandbox. It still runs token auth — see [token]: rejecting unauthenticated
 * POSTs is what jupyter_server offers non-browser clients. The port is not chosen
 * by us — `--ServerApp.port=0` lets the OS pick and the server reports what it
 * bound in its runtime file, which removes the race in picking a free port and
 * hoping it is still free a moment later.
 *
 * **A start is complete when the server answers, not when its runtime file exists.** That file is
 * written before `jupyter_server` starts its event loop and awaits its extension start hooks, so a
 * port it names can accept a connection and stay silent for seconds; [start] therefore waits for a
 * `GET api/status` answered 2xx (ADR-0193).
 *
 * Every per-Space input - the environment, the runtime dir, the Contents API root - is derived
 * from the Space [start] is handed, so one launcher serves whichever Space it is asked for. Its
 * settings are read at every start, never kept: a Space configured on the home after its last run
 * starts with what was saved, whether the home's Run or a cell's restart is what starts it. Its
 * startup script, if it has one, runs to completion before the server and must exit 0.
 *
 * [stop] asks the server to stop with `POST api/shutdown`, JupyterLab's own stop
 * (`jupyterlab@7f0e690 packages/mainmenu-extension/src/index.ts`, `CommandIDs.shutdown`). No signal
 * can stop it cleanly: the process is proot, which ignores SIGTERM (what `Process.destroy()`
 * sends), and SIGKILL ends the whole tree through `PTRACE_O_EXITKILL`
 * (`tools/proot/patches/exitkill.patch`) without the server telling its kernels, flushing a
 * notebook or reporting a stop. `TwoSpacesAtOnceDeviceTest` measures all three.
 *
 * ```
 * spaceServerLauncher(context).start(space)
 * ```
 */
class JupyterServerLauncher(
  private val sources: JupyterServerSpaceSources,
  private val timeouts: JupyterServerTimeouts = JupyterServerTimeouts(),
  private val logging: JupyterServerLogging = JupyterServerLogging(),
  private val client: OkHttpClient = OkHttpClient(),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ServerLauncher {
  /**
   * The process [start] last launched. Atomic because [SpaceServer.awaitExitOf] reads it from
   * `applicationScope` without the start lock: the write must be published to that coroutine, or a
   * stale read tells [isRunning] a running server is gone and reports the Space stopped.
   */
  private val process = AtomicReference<Process?>(null)

  /** What the running server reported, so [stop] knows where to ask it to stop. */
  private var connection: ServerConnection? = null

  /**
   * What decides a start is finished: an answered `GET api/status`, not a parsed runtime file - the
   * file is written before the extension start hooks finish, so a port it names can be silent for
   * seconds after (ADR-0193).
   */
  private val servingProbe = ServingProbe(client, ioDispatcher = ioDispatcher)

  /**
   * Fresh per launch. Loopback already keeps the server inside this app's sandbox, but
   * a token is what jupyter_server offers non-browser clients: without one it rejects
   * every POST with an XSRF error, and disabling that check would be the weaker answer.
   */
  private val token: String = SecureRandom().let { random ->
    ByteArray(TOKEN_BYTES).also(random::nextBytes).joinToString("") { "%02x".format(it) }
  }

  override suspend fun start(space: Space): ServerConnection {
    stop()
    val dirs = sources.dirsFor(space)
    val settings = sources.settingsFor(space)
    val defaultKernel = sources.defaultKernelFor(space)
    val runtime = sources.runtimeFor(space, settings)
    prepareWritableDirs(dirs, runtime, ioDispatcher, logging.archiveCaps, logging.clock)
    runStartupScript(runtime, dirs.runtime, settings.startupScript)
    val launch = launchFor(dirs, settings, runtime, defaultKernel)
    val started = withContext(ioDispatcher) {
      jupyterServerProcess(runtime, dirs, launch, sources.debuggable).start()
    }
    process.set(started)
    val reported = awaitConnection(dirs.runtime) ?: failStart(started, dirs.runtime)
    return reported.also { connection = it }
  }

  /** The launch one [start] hands its command line and process, from what the Space resolved. */
  private fun launchFor(
    dirs: SpaceDirs,
    settings: SpaceSettings,
    runtime: SpaceRuntime,
    defaultKernel: String,
  ): JupyterServerLaunch = JupyterServerLaunch(
    rootDir = dirs.inRoot(dirs.workspace),
    token = token,
    idleShutdownMinutes = settings.idleShutdownMinutes,
    terminalShell = runtime.terminalShell,
    defaultKernel = defaultKernel,
    mcpPort = sources.mcpPortFor(),
  )

  /**
   * Runs [script], when there is one, and waits for it: blocking a thread as [awaitExit] does, and
   * interruptible, so a cancelled start frees it. The bound is the script's own ([startupScriptArgs]).
   */
  private suspend fun runStartupScript(runtime: SpaceRuntime, runtimeDir: File, script: String) {
    if (script.isBlank()) return
    val startupTimeout = timeouts.startupScriptTimeout
    val scriptProcess = startupScriptProcess(runtime, runtimeDir, script, startupTimeout)
    val status = runInterruptible(ioDispatcher) {
      val started = scriptProcess.start()
      started.waitFor()
    }
    requireStartupScriptSucceeded(status, runtimeDir, startupTimeout)
  }

  /**
   * Asks the server to stop and waits up to [JupyterServerTimeouts.stopTimeout] for its process to exit.
   *
   * A server that outlives the wait, or one that never reported a port to ask, is logged and kept
   * rather than thrown about: [isRunning] stays true, which is what the process actually is, and
   * the idle backstop that calls this runs on a scope with no handler to catch a throw.
   */
  override suspend fun stop() {
    val launched = process.get()
    val running = launched?.takeIf { it.isAlive }
    connection?.takeIf { running != null }?.let { postShutdown(it) }
    if (running != null && !exitsWithinStopTimeout(running)) {
      val cause =
        IllegalStateException("$running still alive ${timeouts.stopTimeout} after api/shutdown; expected exit")
      val lifecycleLog = logging.lifecycle
      return lifecycleLog.failed(OUTLIVED_SHUTDOWN, cause)
    }
    process.set(null)
    connection = null
  }

  override fun isRunning(): Boolean {
    val running = process.get()
    return running?.isAlive == true
  }

  /**
   * Blocks a thread in `waitFor()` rather than polling: Android's `Process` has no `onExit()`, and
   * a poll would wake a backgrounded app for nothing. Interruptible, so cancelling the waiter frees
   * the thread.
   */
  override suspend fun awaitExit() {
    val running = process.get() ?: return
    runInterruptible(ioDispatcher) { running.waitFor() }
  }

  /**
   * Why the server stopped, or null while it is alive. Values above 128 are
   * `128 + signal`, which is how a seccomp kill (SIGSYS, 159) shows up.
   */
  fun exitCode(): Int? {
    val running = process.get()
    val ended = running?.takeIf { !it.isAlive }
    return ended?.exitValue()
  }

  /**
   * `POST api/shutdown` with the server's token. Its answer is not read, and a failure is not
   * raised: a server that exits mid-answer has answered, and [exitsWithinStopTimeout] is what decides.
   */
  private suspend fun postShutdown(server: ServerConnection) {
    val request = Request.Builder()
      .url(server.baseUrl + "api/shutdown")
      .header("Authorization", "token ${server.token}")
      .post(ByteArray(0).toRequestBody())
      .build()
    withContext(ioDispatcher) { runCatching { client.newCall(request).execute().close() } }
  }

  private suspend fun exitsWithinStopTimeout(running: Process): Boolean {
    val stopTimeout = timeouts.stopTimeout
    return withContext(ioDispatcher) {
      running.waitFor(stopTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    }
  }

  private suspend fun awaitConnection(runtimeDir: File): ServerConnection? = withTimeoutOrNull(timeouts.startTimeout) {
    /** Polls for a port that answers, or for the process dying first, until the timeout ends it. */
    suspend fun poll(): ServerConnection? {
      while (true) {
        val reported = withContext(ioDispatcher) { JupyterRuntimeFile.read(runtimeDir) }
        val server = reported?.toConnection(token)
        if (server != null && servingProbe.answers(server)) return server
        val launched = process.get()
        if (launched?.isAlive != true) return null
        delay(POLL_INTERVAL)
      }
    }
    poll()
  }

  private suspend fun failStart(started: Process, runtimeDir: File): Nothing {
    stop()
    val log = withContext(ioDispatcher) { logTail(jupyterServerLogFile(runtimeDir)) }
    error(
      "jupyter_server did not answer api/status within ${timeouts.startTimeout} (alive=${started.isAlive}); " +
        "expected a 2xx; log:\n$log",
    )
  }

  private companion object {
    const val TOKEN_BYTES = 32
    const val OUTLIVED_SHUTDOWN = "jupyter_server outlived api/shutdown"
    val POLL_INTERVAL = 100.milliseconds
  }
}

private fun JupyterRuntimeFile.toConnection(token: String) =
  ServerConnection(baseUrl = url.ifBlank { "http://127.0.0.1:$port/" }, port = port, token = token)

/**
 * The Space's writable state as a start leaves it: directories provisioned, both pip.confs in
 * place, `etc/resolv.conf` fresh for the gnu resolver, the finished run's server log archived, and
 * `run/` and `tmp/` cleared of a dead run's files. All of it under [ioDispatcher] - none of it
 * belongs on the caller's thread.
 */
private suspend fun prepareWritableDirs(
  dirs: SpaceDirs,
  runtime: SpaceRuntime,
  ioDispatcher: CoroutineDispatcher,
  serverLogCaps: ErrorLogCaps,
  clock: () -> Long,
) {
  withContext(ioDispatcher) {
    dirs.ensure()
    SpacePipConfig.ensure(dirs.spaceDir)
    runtime.writeGnuResolvConf() // glibc's resolver reads etc/resolv.conf; musl's cannot (ADR-0166)
    rotateServerLog(dirs, serverLogCaps, clock()) // before the clear, or the log dies with run/ (ADR-0167)
    dirs.clearRuntime() // a stale jpserver-<pid>.json would advertise a dead port
    dirs.clearScratch() // proot's and the kernels' temp dirs belong to runs that are over
  }
}

/**
 * The server process, configured but not started - [launch] is the launch as a value, the way
 * [jupyterServerArguments] makes the command line one.
 *
 * Separated for the same reason and asserted the same way: starting a real jupyter_server is a
 * tablet gate, so what a JVM test can own is how the process was set up before anyone ran it.
 */
internal fun jupyterServerProcess(
  runtime: SpaceRuntime,
  dirs: SpaceDirs,
  launch: JupyterServerLaunch,
  debuggable: Boolean,
): ProcessBuilder {
  val builder = runtime.processBuilder(
    // JUPYTER_RUNTIME_DIR and the faulthandler both come from SpaceRuntime.environment(),
    // so every Space process - not just the server - agrees on where runtime files live.
    //
    // `root_dir` is the workspace, which is also the process's cwd through the runtime's proot
    // `-w`. `root_dir` defaults to `os.getcwd()` (`serverapp.py:1842-1848`), so upstream the two
    // are one directory and everything downstream is written against that - and here they cannot
    // disagree, because both are derived from [dirs]. A terminal is the client that proves it:
    // `PtyWithClients` inherits this cwd whenever the POST carries none
    // (`terminado/management.py:225-232`). See [JupyterServerWorkingDirTest].
    jupyterServerArguments(launch, debuggable),
    // Server-process-only, unlike everything SpaceRuntime.environment() sets: fastmcp is loaded by
    // this process alone, and a person's own `fastmcp` in a terminal keeps its notice. Laid last,
    // so a Space's own variable of the same name cannot turn it back on.
    mcpServerEnvironment(),
  )
  builder.redirectErrorStream(true)
  return builder.redirectOutput(jupyterServerLogFile(dirs.runtime))
}

/**
 * One home for the live log's path: [jupyterServerProcess] writes it and a failed start reads it.
 * The finished runs' copies are [SpaceDirs.serverLogs]' (ADR-0167).
 */
internal fun jupyterServerLogFile(runtimeDir: File): File = File(runtimeDir, "jupyter_server.log")

/**
 * The server's command line, as a value rather than a side effect of starting one.
 *
 * Separated so it can be asserted without a Space: starting a real jupyter_server is a tablet
 * gate. [JupyterServerLaunch.rootDir] is what makes the server and the app agree about where a
 * notebook is - it went unset for eight steps, which left the Contents API rooted at whatever cwd
 * `ProcessBuilder` gave it, and nothing noticed because nothing but the app read the files.
 */
internal fun jupyterServerArguments(launch: JupyterServerLaunch, debuggable: Boolean): List<String> {
  val connection = serverConnectionArguments(launch)
  val lifecycle = serverLifecycleArguments(launch)
  return connection + lifecycle + serverLogArgument(debuggable) + mcpServerArgs(launch.token, launch.mcpPort)
}

/** The server's address, root, auth and shell - the arguments that make it this Space's server. */
private fun serverConnectionArguments(launch: JupyterServerLaunch): List<String> {
  val terminalShell = launch.terminalShell
  return listOf(
    "-m", "jupyter_server",
    "--ServerApp.ip=$LOOPBACK_HOST",
    "--ServerApp.port=0", // the OS picks; the runtime file reports what was bound
    "--ServerApp.root_dir=${launch.rootDir}",
    // proot's `-0` makes every process see uid 0, which `apk add` needs, and jupyter_server refuses
    // to start as root without this flag (jupyter_server 2.20.0 `serverapp.py` `ServerApp.start_app`).
    "--allow-root",
    // Unix domain sockets rather than TCP for the kernel transport. Everything here
    // is one app on one device, so kernels need no ports and no network stack at all.
    // It also avoids jupyter_client validating the kernel IP against every local
    // interface, which it does via psutil.net_if_addrs() - that segfaults on Android.
    "--KernelManager.transport=ipc",
    "--IdentityProvider.token=${launch.token}", // ServerApp.token is deprecated since jupyter_server 2.0
    // Terminado spawns *this* shell, rather than whatever a PATH search turns up. Unpinned,
    // `jupyter_server_terminals/app.py:initialize_configurables` resolves it as
    //   [os.environ.get("SHELL") or which("sh")]
    // and then appends `-l`, because that append is guarded on `shell_override is None` and this
    // server's stdout is a file rather than a tty (`start` calls `redirectOutput`). The login shell
    // is the wrong half: it would source a profile out of the image that nothing has audited.
    //
    // A **list**, never a string: the same function runs `shlex.split` over a string value, so a
    // path would be one quoting rule away from being torn in two, while a list reaches ptyprocess
    // as the argv it already is. Measured against jupyter_server 2.20.0 and
    // jupyter_server_terminals 0.5.4 - the versions in `tools/rootfs/requirements.lock` - rather
    // than assumed to parse. [JupyterServerLaunch.terminalShell] is the runtime's resolved pick - the
    // same entry `SHELL` names, so the two can never disagree.
    """--ServerApp.terminado_settings={"shell_command": ["${terminalShell.path}"]}""",
  )
}

/** The server's idle cull, default kernel and delete semantics - how it treats what is in its root. */
private fun serverLifecycleArguments(launch: JupyterServerLaunch): List<String> {
  val idleShutdownMinutes = launch.idleShutdownMinutes
  val idleShutdown = idleShutdownMinutes.minutes
  val idleTimeoutSeconds = idleShutdown.inWholeSeconds
  return listOf(
    // The server may stop itself. `shutdown_no_activity_timeout` fires only while **no
    // kernels** exist (serverapp.py `shutdown_no_activity` returns early when `len(km) != 0`),
    // and idle kernels are culled first by `MappingKernelManager.cull_idle_timeout`. Culling
    // skips kernels with a connected websocket (`cull_connected` defaults False), so an open
    // notebook keeps its kernel no matter how long it idles - and once every kernel is gone the
    // server follows within ~a minute. Both timers take the Space's one idle setting, since
    // neither fires without the other, and both read `0` as never; a closed notebook's kernel
    // survives at most the setting plus the 60 s cull poll, which is what makes it measurable.
    "--ServerApp.shutdown_no_activity_timeout=$idleTimeoutSeconds",
    "--MappingKernelManager.cull_idle_timeout=$idleTimeoutSeconds",
    "--MappingKernelManager.cull_interval=60",
    // What a session asked for no kernel starts, and what `GET api/kernelspecs` answers as `default`
    // (`usr/lib/python3.12/site-packages/jupyter_client/multikernelmanager.py` `default_kernel_name`;
    // `jupyter_server/services/kernelspecs/handlers.py`) - so the kernel a new notebook records.
    "--MappingKernelManager.default_kernel_name=${launch.defaultKernel}",
    // A file deleted through the Contents API is gone, as one the explorer deletes is. Left on, the
    // default, `send2trash` (in the rootfs) moves it into a hidden `~/.local/share/Trash` nothing empties
    // (`usr/lib/python3.12/site-packages/jupyter_server/services/contents/filemanager.py`, `delete_file`).
    "--FileContentsManager.delete_to_trash=False",
    "--no-browser",
  )
}

/**
 * The server's own account, at the level the build can use. A release APK reports no
 * `ApplicationInfo.FLAG_DEBUGGABLE`, and nobody holding a phone has the debugger session DEBUG
 * exists for, so a release logs at INFO: the start, the warnings and a traceback, without the
 * per-request and per-extension chatter of the boot.
 *
 * The debug build keeps DEBUG because the server's own account is the half of every kernel
 * investigation we could not otherwise see: the execution stall cost six sightings partly for
 * this reason, because our log could say "nothing came back" and never which of
 * `Nudge: attempt N`, `No such channel` or `Received message on closed websocket` the server was
 * reporting at the time - three mutually exclusive causes with three different fixes. It costs
 * nothing on screen: `redirectOutput` sends it to `run/jupyter_server.log`, this run's file alone
 * - each start first archives the run before it under the Space's `server-logs/` (ADR-0167) - so
 * it never touches logcat. Read it with
 *   adb shell run-as com.jupydroid.app cat files/spaces/base/run/jupyter_server.log
 *
 * The level the server logs at, as the one argument that names it.
 *
 * The literals are whole rather than assembled from a `--ServerApp.log_level=` prefix, so a
 * before/after pair can be told apart in the built artifact - the only thing standing between a
 * cached build and a fabricated pair ([JupyterServerProcessLogLevelTest]).
 */
private fun serverLogArgument(debuggable: Boolean): String {
  if (debuggable) return "--ServerApp.log_level=DEBUG"
  return "--ServerApp.log_level=INFO"
}

/**
 * jupyter-server-mcp's port, and the entry that points the agent at it.
 *
 * The port is picked per launch because upstream's fixed default, [UPSTREAM_MCP_PORT], is one port
 * for every Space, and a second Space running at once fails to bind it. The host is pinned because
 * `MCPServer.host` defaults to `localhost`, for which uvicorn binds IPv4 and IPv6 separately
 * (`usr/lib/python3.12/site-packages/jupyter_server_mcp/mcp_server.py` `_capture_bound_port`); on
 * [LOOPBACK_HOST] it binds the port [freeLoopbackPort] found free.
 *
 * The persona manager's own entry is `http://localhost:<mcp_port>/mcp` with no headers
 * (`usr/lib/python3.12/site-packages/jupyter_ai_persona_manager/persona_manager.py`
 * `_default_builtin_mcp_servers` in the shipped rootfs), and the image's MCP middleware refuses any
 * caller without the server's token (`usr/lib/python3.12/site-packages/jupydroid_mcp_bearer.py`).
 * So the entry is set whole, header included. traitlets 5.16.1 reads a list of dicts from the command
 * line only as a Python literal (`Container.from_string_list`, `literal_eval`); the token is hex, so
 * it needs no quoting.
 */
private fun mcpServerArgs(token: String, mcpPort: Int): List<String> = listOf(
  "--MCPExtensionApp.mcp_port=$mcpPort",
  "--MCPServer.host=$LOOPBACK_HOST",
  "--PersonaManager.builtin_mcp_servers=[{'type': 'http', 'name': '$MCP_SERVER_NAME', " +
    "'url': 'http://$LOOPBACK_HOST:$mcpPort/mcp', " +
    "'headers': [{'name': 'Authorization', 'value': 'Bearer $token'}]}]",
)

/**
 * What the MCP server is told about itself through the environment, beside [mcpServerArgs]' argv.
 *
 * `off` is fastmcp's own switch for the PyPI check its banner makes
 * (`usr/lib/python3.12/site-packages/fastmcp/settings.py` `check_for_updates`, read from
 * `FASTMCP_CHECK_FOR_UPDATES`), and it has to be set: the banner's `check_for_newer_version()` is a
 * **synchronous** `httpx2.get(PYPI_URL, timeout=2.0)` with a 12 h disk cache in front of it
 * (`usr/lib/python3.12/site-packages/fastmcp/utilities/version_check.py`), called from
 * `log_server_banner` inside the extension's start hook
 * (`usr/lib/python3.12/site-packages/jupyter_server_mcp/mcp_server.py`,
 * `_run_http_async_without_signals`) - so the request has to finish before the loop that answers
 * `api/status` can run, and a cache miss on a slow network costs the wait its full timeout.
 *
 * Nothing on a phone reads an upgrade notice for a library it cannot upgrade.
 */
private fun mcpServerEnvironment(): Map<String, String> = mapOf("FASTMCP_CHECK_FOR_UPDATES" to "off")

/** `MCPExtensionApp.mcp_name`'s default, which the persona manager's own entry also uses. */
private const val MCP_SERVER_NAME = "Jupyter MCP Server"
