package com.jupydroid.app.data.space

import kotlinx.serialization.json.JsonObject
import java.io.BufferedReader
import java.io.InputStream
import kotlin.concurrent.thread

/** A started server and the settings it is told once the handshake lands - one launch, two halves. */
class PylspStart(val process: Process, val settings: JsonObject = JsonObject(emptyMap()))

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
internal fun drainStderr(stderr: InputStream, log: SpaceLifecycleLog) = thread(isDaemon = true, name = "lsp-stderr") {
  BufferedReader(stderr.reader()).forEachLine { log.reached("lsp.stderr", mapOf("line" to it)) }
}
