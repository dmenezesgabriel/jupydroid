package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.SpaceSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The level [jupyterServerArguments] decides reaches the process the launcher actually starts, rather than
 * being a value only the argument builder knows: `JupyterServerLauncher.start` runs
 * [jupyterServerProcess], so its command line is the one a release build's server logs under.
 *
 * Asserted on the argv, as [JupyterServerWorkingDirTest] asserts the cwd, because a real server is a
 * tablet gate.
 */
class JupyterServerProcessLogLevelTest {
  private val baseDir = File("/data/data/com.jupydroid.app/files/spaces/base")
  private val dirs = SpaceDirs(baseDir)

  @Test
  fun aReleaseProcessCarriesInfoAndNothingElse() {
    val levels = levelsOf(process(debuggable = false).command())

    assertEquals(listOf("--ServerApp.log_level=INFO"), levels)
  }

  private fun levelsOf(command: List<String>): List<String> = command.filter { it.startsWith("--ServerApp.log_level=") }

  private fun process(debuggable: Boolean) = jupyterServerProcess(
    runtime = SpaceRuntime(baseDir, File("/data/app/abc==/lib/arm64")),
    dirs = dirs,
    launch = JupyterServerLaunch(
      rootDir = dirs.inRoot(dirs.workspace),
      token = "t",
      idleShutdownMinutes = SpaceSettings().idleShutdownMinutes,
      defaultKernel = "python3",
      mcpPort = 41234,
    ),
    debuggable = debuggable,
  )
}
