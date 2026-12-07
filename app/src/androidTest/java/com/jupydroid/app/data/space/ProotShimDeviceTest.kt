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
 * **The shipped `jupydroid-proot` shim, run as a Space process, reaches the app's spawn
 * service** - the whole T2 loop where only a device can run it: musl Python under proot,
 * an abstract `LocalSocket` the app's JVM cannot see without Android, and a real sibling
 * `libproot.so` at the far end.
 *
 * The base Space's own rootfs stands in as the "container" image, as in
 * [SiblingProotServiceDeviceTest]; `--rootfs=/` names it exactly as `pd` would.
 *
 * ```
 * adb shell am instrument -w -e class com.jupydroid.app.data.space.ProotShimDeviceTest \
 *   com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ProotShimDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val spaceDir = baseSpaceDir(context)

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking {
      baseSpaceInstaller(context).installIfNeeded()
      JupydroidProotShim.install(spaceDir, openAsset = { context.assets.open(it) })
    }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private fun serviceJob(): SpawnSocket = checkNotNull(
    SocketProotLauncherService(
      socketName = SocketProotLauncherService.socketNameFor(BASE_SPACE.id),
      spaceDir = spaceDir,
      launcher = ProotSiblingLauncher(File(context.applicationInfo.nativeLibraryDir)),
    ).listenIn(scope),
  ) { "the spawn socket for ${BASE_SPACE.id} could not bind" }

  /** The headline: the shim's own argv crosses the socket, a guest echoes, its status comes back. */
  @Test
  fun theShimRunsAGuestThroughTheService() = runBlocking {
    val service = serviceJob()
    try {
      val process = spaceRuntime(context, BASE_SPACE)
        .execProcessBuilder(
          listOf(
            "/usr/local/bin/jupydroid-proot",
            "--rootfs=/",
            "--cwd=/",
            "--bind=/dev",
            "/bin/echo",
            "shim-spawned-guest",
          ),
        )
        .start()

      val out = process.inputStream.readBytes().toString(Charsets.UTF_8)
      val err = process.errorStream.readBytes().toString(Charsets.UTF_8)
      val status = process.waitFor()
      Log.i(TAG, "shim guest out: ${out.trim()} (status $status, err: ${err.trim()})")
      assertTrue("stdout: $out, stderr: $err", "shim-spawned-guest" in out)
      assertEquals(0, status)
    } finally {
      service.close()
    }
  }

  private companion object {
    const val TAG = "JupydroidSpace"
  }
}
