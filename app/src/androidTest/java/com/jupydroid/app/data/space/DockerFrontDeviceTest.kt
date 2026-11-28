package com.jupydroid.app.data.space

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.domain.model.BASE_SPACE
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **The `docker` front, end to end, where only a device can run it**: the front's script
 * exec'd as a Space process, the pip-installed `proot_distro` under the Space's `pkgs`,
 * `PD_PROOT_BIN` resolving to the shim, and a `docker run` crossing the socket into
 * [SocketProotLauncherService] to come back as a real sibling `libproot.so` session -
 * the same loop [ProotShimDeviceTest] proves for the shim alone.
 *
 * A pull is a musl Python job against Docker Hub, so the network has to be up; the run's
 * guest is the Space's own Alpine - downloaded by the pull, never shipped.
 *
 * ```
 * adb shell am instrument -w -e class com.jupydroid.app.data.space.DockerFrontDeviceTest \
 *   com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class DockerFrontDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val spaceDir = baseSpaceDir(context)
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking {
      baseSpaceInstaller(context).installIfNeeded()
      SpaceDirs(spaceDir).ensure()
      JupydroidProotShim.install(spaceDir, openAsset = { context.assets.open(it) })
      JupydroidDockerFront.install(spaceDir, openAsset = { context.assets.open(it) })
      ProotDistroInstall.ensureInstalled(
        spaceDir,
        run = {
          boundedShellOutcome(spaceRuntime(context, BASE_SPACE), "proot-distro-install", it, STARTUP_SCRIPT_TIMEOUT)
        },
      )
    }
  }

  private fun serviceJob(): AutoCloseable = SocketProotLauncherService(
    socketName = SocketProotLauncherService.socketNameFor(BASE_SPACE.id),
    spaceDir = spaceDir,
    launcher = ProotSiblingLauncher(File(context.applicationInfo.nativeLibraryDir)),
  ).listenIn(scope)

  /** `docker <args>` as a Space process - what a terminal's `docker …` line runs. */
  private fun dockerInSpace(vararg args: String): ProcessOutcome {
    val process = spaceRuntime(context, BASE_SPACE)
      .execProcessBuilder(listOf("/usr/local/bin/docker", *args))
      .redirectErrorStream(true)
      .start()
    val output = process.inputStream.bufferedReader().use { it.readText() }
    return ProcessOutcome(process.waitFor(), output.trim()).also {
      Log.i(TAG, "docker ${args.joinToString(" ")} -> ${it.exitCode}: ${it.output.takeLast(300)}")
    }
  }

  /** The front's own word for what it is - no pd internals leak into the answer. */
  @Test
  fun versionNamesTheEngine() = runBlocking {
    val outcome = dockerInSpace("version")

    assertEquals("output: ${outcome.output}", 0, outcome.exitCode)
    assertTrue("output: ${outcome.output}", "proot-distro" in outcome.output)
  }

  /** pull lands the image, `run` finds the container, and the guest's line comes back. */
  @Test
  fun pullThenRunAnswersFromTheGuest() = runBlocking {
    val service = serviceJob()
    try {
      val pull = dockerInSpace("pull", "alpine")
      assertEquals("pull output: ${pull.output}", 0, pull.exitCode)

      val magic = "docker-front-${System.currentTimeMillis() % 100000}"
      val run = dockerInSpace("run", "alpine", "echo", magic)
      assertTrue("run output: ${run.output}", magic in run.output)
      assertEquals("run output: ${run.output}", 0, run.exitCode)
    } finally {
      service.close()
    }
  }

  /** `docker images` is pd's manifest cache - the pull's entry must be in it. */
  @Test
  fun imagesListsWhatAPullLanded() = runBlocking {
    dockerInSpace("pull", "alpine")

    val images = dockerInSpace("images")
    assertEquals("images output: ${images.output}", 0, images.exitCode)
    assertTrue("images output: ${images.output}", "alpine" in images.output)
  }

  private companion object {
    const val TAG = "JupydroidSpace"
  }
}
