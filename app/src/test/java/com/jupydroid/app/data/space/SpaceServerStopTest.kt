@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a stop settles: the launcher is asked, the Space reads Stopped between two runs,
 * the stopped server's spare goes with it, and a server the launcher could not stop keeps
 * reading Running until its own process exits.
 *
 * Split out of `SpaceServerTest` once that file crossed the 500-line file-length gate.
 */
class SpaceServerStopTest : SpaceServerFixture() {
  @Test
  fun stop_asksTheLauncherToStopTheServer() = runTest {
    val launcher = RecordingServerLauncher()
    val server = server(launcher)
    server.connection()

    server.stop()
    runCurrent()

    assertEquals(1, launcher.stopCount)
    assertEquals(listOf(true, false), reported)
  }

  /**
   * A stop publishes Stopped itself. Left to the exit watcher alone, the `false` is dropped
   * whenever a start follows before the watcher runs - it returns on the launcher forgetting the
   * process, then finds the *next* server alive and stays silent, so the row never flips.
   */
  @Test
  fun stop_thenStart_reportsStoppedBetweenTheRuns() = runTest {
    val server = server(RecordingServerLauncher())
    server.connection()

    server.stop()
    server.connection()
    runCurrent()

    assertEquals(listOf(true, false, true), reported)
  }

  /** A spare belongs to the server that started it, so a stop may not hand it out. */
  @Test
  fun stop_dropsTheSpareTheStoppedServerStarted() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()
    runCurrent() // the spare starts

    server.stop()

    assertNull(server.claimSpareKernel())
  }

  /** A spare still starting is dropped too: its server is going away underneath it. */
  @Test
  fun stop_dropsASpareThatIsStillStarting() = runTest {
    val spareStarted = CompletableDeferred<BareKernel>()
    val server = server(RecordingServerLauncher(), prestart = { spareStarted.await() })
    server.connection()
    runCurrent()

    server.stop()
    val claim = async { server.claimSpareKernel() }
    runCurrent()
    spareStarted.complete(BareKernel("spare", "python3"))

    assertNull(claim.await())
  }

  /**
   * A launcher that could not stop its process keeps it - `isRunning` is what the process is - so
   * the Space keeps reading Running, and says Stopped when that process finally goes.
   */
  @Test
  fun stop_keepsAServerTheLauncherCouldNotStopAndReportsItWhenItGoes() = runTest {
    val launcher = RecordingServerLauncher(survivesStop = true)
    val server = server(launcher)
    server.connection()

    server.stop()
    assertEquals("a server still alive was reported stopped", listOf(true), reported)

    launcher.exit()
    runCurrent()

    assertEquals(listOf(true, false), reported)
  }

  /**
   * The count has to survive a stop. `PerRunningServer` keys its client cache on it, so a count
   * that restarted at 1 would hand a client built for the stopped server to its replacement.
   */
  @Test
  fun connection_countsAcrossAStopSoAClientCannotReuseAStoppedServersConnection() = runTest {
    val server = server(RecordingServerLauncher())
    val first = server.connection()

    server.stop()
    val second = server.connection()

    assertTrue(
      "the start after a stop must be a later generation, got ${first.generation} then ${second.generation}",
      second.generation > first.generation,
    )
  }
}
