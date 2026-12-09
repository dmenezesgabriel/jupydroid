package com.jupydroid.app.data.space

import android.net.LocalServerSocket
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.domain.port.SiblingProotLaunch
import com.jupydroid.app.domain.port.SiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Executors

/**
 * **A name the platform still holds is reported, survived, and free at the next start.**
 *
 * The three claims the failure path makes, none of which a JVM test can answer: `android.net` and
 * `android.util.Log` are stubs off-device. The log handed to the socket is the *real*
 * [LogcatSpaceLifecycleLog], and the line is read back off the device's own log through the
 * instrumentation's shell uid - not from a fake's recording - so the tag and the priority are what
 * a person reading `adb logcat -s JupydroidSpace` sees.
 *
 * The Space "keeps running" in the sense the code can be held to: [SpaceSpawnSockets] is driven by
 * a collector on `applicationScope`, where a throw is the process, so a refused bind must return
 * normally and the object must still serve the next transition. This test continues running after
 * the refusal and then performs that transition, which is both halves.
 */
@RunWith(AndroidJUnit4::class)
class SpawnSocketHeldNameDeviceTest {
  // A thread of its own: `accept()` parks a whole thread, and a shared pool would borrow one from
  // whatever else the instrumentation is doing.
  private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + io)
  private val spaceDir by lazy {
    File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "held-name-test").apply { mkdirs() }
  }

  @After
  fun stopScope() {
    scope.cancel()
    io.close()
  }

  @Test
  fun aHeldNameIsLoggedAsAFailureAndTheNextStartBinds() = runBlocking {
    val name = SocketProotLauncherService.socketNameFor(spaceId)
    val opened = mutableListOf<SpawnSocket?>()
    val sockets = SpaceSpawnSockets(open = { id -> openInto(id, opened) }, log = LogcatSpaceLifecycleLog)

    // A start whose name is still held, as a Stop that has not finished freeing it would leave it.
    val holder = LocalServerSocket(name)
    try {
      sockets.sync(setOf(spaceId))
    } finally {
      holder.close()
    }

    assertNull("a held name must not open a socket", opened.single())
    val lines = logcatLines()
    val named = lines.filter { line -> line.contains(name) && line.startsWith(ERROR_TAG) }
    assertTrue("no '$ERROR_TAG' line names '$name': $lines", named.isNotEmpty())
    assertTrue("the refusal stage is missing from the log: $lines", lines.any { it.contains(refusalStage(name)) })

    // Stop, then Run, with the name free again: the same object must still be serving.
    sockets.sync(emptySet())
    sockets.sync(setOf(spaceId))

    val rebound = checkNotNull(opened.last()) { "the next start did not bind once the name was free" }
    rebound.close()
  }

  /** One open, appended as the collector's own lambda does, so the test can see what it answered. */
  private fun openInto(spaceId: String, opened: MutableList<SpawnSocket?>): SpawnSocket? {
    val socket = service(spaceId).listenIn(scope, LogcatSpaceLifecycleLog)
    opened += socket
    return socket
  }

  private fun service(spaceId: String) = SocketProotLauncherService(
    socketName = SocketProotLauncherService.socketNameFor(spaceId),
    spaceDir = spaceDir,
    launcher = NoSpawnLauncher,
  )

  /**
   * The device's own log, read as the instrumentation's shell uid, so the entry is the one logcat
   * printed under its tag rather than a recorder's copy of the call.
   */
  private fun logcatLines(): List<String> {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation = instrumentation.uiAutomation
    val descriptor = automation.executeShellCommand(LOGCAT_COMMAND)
    val stream = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
    val reader = stream.bufferedReader()
    return reader.use { it.readLines() }
  }

  /** The stage the code promised: the bind failed, so no sibling spawn until the next start. */
  private fun refusalStage(name: String): String = "spawn socket '$name' could not bind"

  /** No client connects in this test, so a launch is a failure rather than a spawn. */
  private object NoSpawnLauncher : SiblingProotLauncher {
    override fun launch(launch: SiblingProotLaunch): SiblingProotProcess =
      error("a client connected: ${launch.command}")
  }

  private companion object {
    /** `Log.e` under `JupydroidSpace`; `-v brief` prints it as `E/JupydroidSpace( 1234): <stage>`. */
    const val ERROR_TAG = "E/JupydroidSpace"

    /** The last 400 lines, filtered to the tag: the refusal lands seconds before this reads it. */
    const val LOGCAT_COMMAND = "logcat -d -s JupydroidSpace -v brief -t 400"

    /** One name per test process, so a leaked name from an earlier run cannot colour this one. */
    val runTag = System.nanoTime()
  }

  private val spaceId = "held-name-$runTag"
}
