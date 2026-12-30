package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.DEFAULT_KERNEL_ID
import com.jupydroid.app.domain.model.DEFAULT_TERMINAL_SHELL_ENTRY
import com.jupydroid.app.domain.model.ErrorLogCaps
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.TerminalShell
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Everything one `jupyter_server` launch is handed besides its process and directories: where its
 * Contents API is rooted, the token its clients authenticate with, the Space settings that shape
 * its culling, and the kernel, shell and MCP port it starts under.
 *
 * One value for both [jupyterServerArguments] and [jupyterServerProcess], so the command line and
 * the process cannot disagree about what a launch is.
 *
 * ```
 * val launch = JupyterServerLaunch("/home/jupydroid", "token", idleShutdownMinutes = 30)
 * jupyterServerArguments(launch, debuggable = true)
 * ```
 */
data class JupyterServerLaunch(
  val rootDir: String,
  val token: String,
  val idleShutdownMinutes: Int,
  val terminalShell: TerminalShell = DEFAULT_TERMINAL_SHELL_ENTRY,
  val defaultKernel: String = DEFAULT_KERNEL_ID,
  val mcpPort: Int = UPSTREAM_MCP_PORT,
)

/** `MCPExtensionApp.mcp_port`'s default (`usr/lib/python3.12/site-packages/jupyter_server_mcp/extension.py`). */
internal const val UPSTREAM_MCP_PORT = 3001

/**
 * The per-Space lookups a [JupyterServerLauncher] resolves on every start: how a process runs under
 * the Space's settings, where its dirs live, the settings themselves, its default kernel, a free
 * loopback port for its MCP server, and whether this build is debuggable.
 *
 * ```
 * JupyterServerLauncher(
 *   JupyterServerSpaceSources(
 *     runtimeFor = { space, settings -> runtimeOf(space, settings) },
 *     dirsFor = { space -> dirsOf(space) },
 *     settingsFor = { space -> storedSettingsOf(space) },
 *     debuggable = true,
 *   ),
 * )
 * ```
 */
class JupyterServerSpaceSources(
  /** How a process runs in the Space under the settings it starts with - its variables among them. */
  val runtimeFor: (Space, SpaceSettings) -> SpaceRuntime,
  /** Where a Space's server writes its runtime files and roots its Contents API. */
  val dirsFor: (Space) -> SpaceDirs,
  /** The Space's settings as stored now - asked once per [JupyterServerLauncher.start]. */
  val settingsFor: suspend (Space) -> SpaceSettings,
  /**
   * The kernel the Space's server starts by default - asked once per start, like [settingsFor], and
   * already checked against the Space's catalogue (`data/disk/DiskKernelSpecs.kt`).
   */
  val defaultKernelFor: suspend (Space) -> String = { DEFAULT_KERNEL_ID },
  /**
   * A free loopback port for the Space's MCP server - asked once per start, like [settingsFor], and
   * as late as it can be, just before the server starts, so another process has the least time to
   * take it.
   */
  val mcpPortFor: () -> Int = ::freeLoopbackPort,
  /**
   * Whether the app this server runs under is a debug build - `ApplicationInfo.FLAG_DEBUGGABLE`,
   * read once in the composition root. It decides the server's own log level: a release APK reports
   * no such flag and logs at INFO, while a debug build keeps DEBUG ([jupyterServerArguments]).
   */
  val debuggable: Boolean,
)

/**
 * How long a start, its startup script and its stop each get before the launcher reports failure.
 *
 * ```
 * JupyterServerTimeouts(stopTimeout = 300.milliseconds)
 * ```
 */
data class JupyterServerTimeouts(
  val startTimeout: Duration = DEFAULT_START_TIMEOUT,
  val startupScriptTimeout: Duration = STARTUP_SCRIPT_TIMEOUT,
  val stopTimeout: Duration = DEFAULT_STOP_TIMEOUT,
) {
  companion object {
    val DEFAULT_START_TIMEOUT = 60.seconds

    /**
     * The whole tree went 772-991 ms after `api/shutdown` in `TwoSpacesAtOnceDeviceTest`, so ten
     * times that is slack.
     */
    val DEFAULT_STOP_TIMEOUT = 10.seconds
  }
}

/**
 * Where the server's logging goes and how its archived logs are pruned: the lifecycle log receives
 * what the launcher reports, [archiveCaps] bounds the finished-run archive, and [clock] stamps the
 * kept files.
 *
 * ```
 * JupyterServerLogging(lifecycle = LogcatSpaceLifecycleLog)
 * ```
 */
class JupyterServerLogging(
  val lifecycle: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
  /** The caps the Space's server-log archive is pruned under at every start (ADR-0167). */
  val archiveCaps: ErrorLogCaps = ErrorLogCaps.DEFAULT,
  val clock: () -> Long = System::currentTimeMillis,
)
