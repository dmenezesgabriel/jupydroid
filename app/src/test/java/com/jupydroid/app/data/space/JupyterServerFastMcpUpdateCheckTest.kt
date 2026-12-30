package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.SpaceSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The server process never checks PyPI on its boot.
 *
 * fastmcp's banner asks `check_for_newer_version()` before uvicorn serves, and with the default
 * `check_for_updates="stable"` that is a **synchronous** `httpx2.get(...)` with a 2 s timeout inside
 * the extension start hook - on the loop that has to answer `api/status`
 * (`usr/lib/python3.12/site-packages/fastmcp/utilities/cli.py` `log_server_banner`,
 * `fastmcp/utilities/version_check.py`). `off` returns before the fetch.
 *
 * Asserted on the process the launcher starts, as [JupyterServerProcessLogLevelTest] asserts the
 * level: a real server is a tablet gate.
 */
class JupyterServerFastMcpUpdateCheckTest {
  private val baseDir = File("/data/data/com.jupydroid.app/files/spaces/base")
  private val nativeDir = File("/data/app/abc==/lib/arm64")

  @Test
  fun theServerProcessIsToldNotToCheckForUpdates() {
    assertEquals("off", process().environment()["FASTMCP_CHECK_FOR_UPDATES"])
  }

  /**
   * A Space's own variables are laid under the derived set and under this, so a person who sets the
   * name in Settings still gets a server that never reaches the network on its boot.
   */
  @Test
  fun aSpacesOwnVariableCannotTurnTheCheckBackOn() {
    val configured = SpaceRuntime(
      spaceDir = baseDir,
      nativeLibraryDir = nativeDir,
      variables = mapOf("FASTMCP_CHECK_FOR_UPDATES" to "stable"),
    )

    assertEquals("off", process(configured).environment()["FASTMCP_CHECK_FOR_UPDATES"])
  }

  private fun process(runtime: SpaceRuntime = SpaceRuntime(baseDir, nativeDir)) = jupyterServerProcess(
    runtime = runtime,
    dirs = SpaceDirs(baseDir),
    launch = JupyterServerLaunch(
      rootDir = "/home/jupydroid",
      token = "t",
      idleShutdownMinutes = SpaceSettings().idleShutdownMinutes,
      defaultKernel = "python3",
      mcpPort = 41234,
    ),
    debuggable = false,
  )
}
