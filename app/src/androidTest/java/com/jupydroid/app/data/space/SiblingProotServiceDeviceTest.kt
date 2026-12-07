package com.jupydroid.app.data.space

import android.net.LocalSocket
import android.net.LocalSocketAddress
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
 * **A request over the per-Space socket spawns a real sibling proot** - the mechanism the whole
 * item stands on, proven where only a device can prove it: `LocalSocket`, the SCM_RIGHTS path,
 * and `libproot.so` all live behind Android APIs no JVM test can stand in for.
 *
 * The base Space's own rootfs stands in as the "container": a sibling `-r` needs only a real
 * rootfs, and the in-root `--rootfs=/` names it exactly as `pd` would name a pulled image's dir.
 *
 * ```
 * adb shell am instrument -w -e class com.jupydroid.app.data.space.SiblingProotServiceDeviceTest \
 *   com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner
 * ```
 */
@RunWith(AndroidJUnit4::class)
class SiblingProotServiceDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking { baseSpaceInstaller(context).installIfNeeded() }
  }

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val socketName = SocketProotLauncherService.socketNameFor(BASE_SPACE.id)

  private fun serviceJob(): SpawnSocket = checkNotNull(
    SocketProotLauncherService(
      socketName = socketName,
      spaceDir = baseSpaceDir(context),
      launcher = ProotSiblingLauncher(File(context.applicationInfo.nativeLibraryDir)),
    ).listenIn(scope),
  ) { "the spawn socket for ${BASE_SPACE.id} could not bind" }

  private fun client(): LocalSocket = LocalSocket().apply {
    connect(LocalSocketAddress(socketName))
  }

  private fun framesOf(socket: LocalSocket): List<SiblingFrame> =
    generateSequence { SiblingLaunchCodec.readFrame(socket.inputStream) }.toList()

  /** The headline: a proot argv arrives on the socket, a guest echoes, its status comes back. */
  @Test
  fun aSpawnedGuestPrintsBack() = runBlocking {
    val service = serviceJob()
    try {
      val frames = exchange(spawnedGuestRequest())
      Log.i(TAG, "spawned-guest frames: $frames")
      val out = stdoutOf(frames)
      assertTrue("stdout: $out", "spawned-guest" in out)
      assertEquals(SiblingFrame.Exited(0), frames.last())
    } finally {
      service.close()
    }
  }

  /** The refusal path reaches the client as guest stderr + 125, not a dead socket. */
  @Test
  fun aRefusedSpawnAnswersInBand() = runBlocking {
    val service = serviceJob()
    try {
      val frames = exchange(refusedSpawnRequest())
      Log.i(TAG, "refusal frames: $frames")
      val err = stderrOf(frames)
      assertTrue("stderr: $err", err.contains("/no-such-rootfs"))
      assertEquals(SiblingFrame.Exited(125), frames.last())
    } finally {
      service.close()
    }
  }

  /** One request written down the socket, then every frame the guest answered with. */
  private fun exchange(request: SiblingSpawnRequest): List<SiblingFrame> = client().use { socket ->
    SiblingLaunchCodec.writeRequest(socket.outputStream, request)
    framesOf(socket)
  }

  private fun stdoutOf(frames: List<SiblingFrame>): String =
    frames.filterIsInstance<SiblingFrame.Stdout>().joinToString("") { String(it.bytes) }

  private fun stderrOf(frames: List<SiblingFrame>): String =
    frames.filterIsInstance<SiblingFrame.Stderr>().joinToString("") { String(it.bytes) }

  /** `/bin/echo` echoing its own name: the guest printed something back at all. */
  private fun spawnedGuestRequest() = SiblingSpawnRequest(
    argv = listOf("--rootfs=/", "--cwd=/", "--bind=/dev", "/bin/echo", "spawned-guest"),
    cwd = "/",
    env = mapOf("PATH" to "/usr/bin:/bin", "HOME" to "/home/jupydroid"),
    pty = false,
  )

  /** A rootfs that does not exist: the launcher must answer 125 in band, not drop the socket. */
  private fun refusedSpawnRequest() = SiblingSpawnRequest(
    argv = listOf("--rootfs=/no-such-rootfs", "/bin/true"),
    cwd = "/",
    env = emptyMap(),
    pty = false,
  )

  private companion object {
    const val TAG = "JupydroidSpace"
  }
}
