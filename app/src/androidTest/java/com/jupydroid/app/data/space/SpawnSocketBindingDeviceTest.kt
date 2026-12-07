package com.jupydroid.app.data.space

import android.net.LocalServerSocket
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.domain.port.SiblingProotLaunch
import com.jupydroid.app.domain.port.SiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotProcess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Executors

/**
 * **A spawn socket's name is free the moment its close returns, and a held name is an answer.**
 *
 * Both halves are the platform's, not our code's: closing a listening abstract socket does not
 * wake a thread blocked in `accept()`, so the blocked call keeps the socket alive and the name
 * stays bound - measured on `SM-X216B` as `accept finished by itself: false` and
 * `rebind after close: Address already in use`. Only a close that waits for the accept loop to
 * end frees the name, which is what makes a Stop→Run rebind land. A JVM test cannot answer any of
 * it: `android.net.LocalServerSocket` is stubbed off-device.
 */
@RunWith(AndroidJUnit4::class)
class SpawnSocketBindingDeviceTest {
  // A thread of its own rather than Dispatchers.IO: `accept()` parks a whole thread, and a shared
  // pool would borrow one from whatever else the instrumentation is doing.
  private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + io)
  private val spaceDir by lazy {
    File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "spawn-socket-test").apply { mkdirs() }
  }

  @After
  fun stopScope() {
    scope.cancel()
    io.close()
  }

  @Test
  fun aSocketIsBindableAgainTheMomentItsCloseReturns() = runBlocking {
    rebindRounds()
  }

  @Test
  fun aHeldNameIsARefusalAndNotAThrow() = runBlocking {
    aHeldNameIsRefused()
  }

  private fun aHeldNameIsRefused() {
    val holder = LocalServerSocket(name(HELD))
    try {
      val opened = runCatching { service(HELD).listenIn(scope) }
      assertTrue("a held name must not throw: ${opened.exceptionOrNull()}", opened.isSuccess)
      assertNull("a held name must not open", opened.getOrNull())
    } finally {
      holder.close()
    }
  }

  private suspend fun rebindRounds() {
    for (round in 0 until REBINDS) rebindAfterAClose(round)
  }

  private suspend fun rebindAfterAClose(round: Int) {
    val socket = checkNotNull(service(round).listenIn(scope)) { "round $round: the first bind was refused" }
    // A running Space's socket is parked in `accept()` when its Stop arrives; that parked call is
    // what keeps the name bound after a close that does not wait for it.
    delay(PARKED_IN_ACCEPT_MS)
    socket.close()
    val reopened = runCatching { service(round).listenIn(scope) }
    assertNotNull(
      "round $round: a rebind after close threw ${reopened.exceptionOrNull()}",
      reopened.getOrNull(),
    )
    val again = reopened.getOrNull()
    again?.close()
  }

  private fun service(round: Int) = SocketProotLauncherService(
    socketName = name(round),
    spaceDir = spaceDir,
    launcher = NoSpawnLauncher,
  )

  /** One name per test and round, so a leaked socket from an earlier round cannot colour a later. */
  private fun name(round: Int): String = "jupydroid-proot-test-$runTag-$round"

  /** No client connects in these tests, so a launch is a test failure rather than a spawn. */
  private object NoSpawnLauncher : SiblingProotLauncher {
    override fun launch(launch: SiblingProotLaunch): SiblingProotProcess = error("a client connected")
  }

  private companion object {
    /** Enough rounds that a close which only sometimes races the accept loop is caught. */
    const val REBINDS = 20
    const val HELD = 1000

    /** Long enough for the accept loop to be parked in `accept()`, which is its steady state. */
    const val PARKED_IN_ACCEPT_MS = 100L

    /** One tag per test process, so a leaked name from an earlier run cannot colour this one. */
    val runTag = System.nanoTime()
  }
}
