@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The client a caller holds for the server that is running *now*: built once per
 * server process and keyed on the connection's generation, so a replacement is never
 * handed the client of the one it replaced, and a passive read never starts a server.
 *
 * Split out of `SpaceServerTest` once that file crossed the 500-line file-length gate;
 * both suites share `SpaceServerFixture`.
 */
class PerRunningServerTest : SpaceServerFixture() {
  /** The launcher decides, not a flag this class sets when it starts something. */
  @Test
  fun liveOrNull_answersForTheProcessRatherThanForWhatWasEverStarted() = runTest {
    val server = server(RecordingServerLauncher(diesAfterFirstStart = true))

    server.connection() // the first process, which this launcher reports as already gone
    assertNull("a dead server must not report itself live", server.liveOrNull())
    server.connection() // its replacement, which survives
    assertNotNull("the replacement is live", server.liveOrNull())
  }

  @Test
  fun perRunningServer_buildsItsClientOnceWhileTheServerLives() = runTest {
    val clients = PerRunningServer(server(RecordingServerLauncher())) { Any() }

    assertSame(clients.get(), clients.get())
  }

  @Test
  fun perRunningServer_buildsAFreshClientWhenTheServerIsReplaced() = runTest {
    val clients = PerRunningServer(server(RecordingServerLauncher(diesAfterFirstStart = true))) { Any() }

    assertNotSame(clients.get(), clients.get())
  }

  /**
   * The rule the exporter needs as much as the gateway does: closing a websocket
   * the server has already forgotten must not boot a whole runtime to do it.
   */
  @Test
  fun perRunningServer_offersNothingRatherThanStartingAServerThatIsNotRunning() = runTest {
    val launcher = RecordingServerLauncher()
    val clients = PerRunningServer(server(launcher)) { Any() }

    assertNull(clients.liveOrNull())
    assertEquals(0, launcher.startCount)
  }

  /**
   * A passive read asked while a stop is still in flight must answer for the settled state.
   * Reading `isRunning` before queueing on the start lock saw a process that was still dying,
   * then started a fresh server the moment the stop let go - the Space the user stopped came
   * back up by itself.
   */
  @Test
  fun perRunningServer_liveOrNull_askedDuringAStopAnswersNullAndStartsNothing() = runTest {
    val launcher = RecordingServerLauncher(holdsStop = true)
    val server = server(launcher)
    val clients = PerRunningServer(server) { Any() }
    clients.get()

    val stopping = async { server.stop() }
    val peeking = async { clients.liveOrNull() }
    runCurrent()
    launcher.releaseStop()

    stopping.await()
    assertNull(peeking.await())
    assertEquals(1, launcher.startCount)
  }

  /** A server that is *gone* answers null too; the next real ask still starts one. */
  @Test
  fun perRunningServer_liveOrNull_answersNothingForAServerThatIsGone() = runTest {
    val launcher = RecordingServerLauncher(diesAfterFirstStart = true)
    val clients = PerRunningServer(server(launcher)) { Any() }
    clients.get()

    assertNull(clients.liveOrNull())
    assertEquals(1, launcher.startCount)
  }

  /** The passive read shares `get`'s client cache: same server, same client, no rebuild. */
  @Test
  fun perRunningServer_liveOrNull_answersTheClientGetBuilt() = runTest {
    val clients = PerRunningServer(server(RecordingServerLauncher())) { Any() }

    assertSame(clients.get(), clients.liveOrNull())
  }
}
