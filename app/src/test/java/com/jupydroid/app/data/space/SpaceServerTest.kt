@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.ServerConnection
import com.jupydroid.app.domain.port.ServerLauncher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SpaceServerTest {
  @Test
  fun connection_installsTheSpaceAndStartsTheServerBeforeHandingOneOut() = runTest {
    val launcher = RecordingServerLauncher()

    server(launcher).connection()

    assertEquals(listOf("install", "start"), installedThenStarted)
    assertEquals(1, launcher.startCount)
  }

  /** Starting the server takes seconds; doing it per caller would pay that every time. */
  @Test
  fun connection_startsTheServerOnceHoweverManyTimesItIsAskedFor() = runTest {
    val launcher = RecordingServerLauncher()
    val server = server(launcher)

    repeat(3) { server.connection() }

    assertEquals(1, launcher.startCount)
  }

  /**
   * **The reason this class exists.** `JupyterServerLauncher.start` begins with `stop()`, so a
   * second lazy starter beside the kernel gateway would kill the kernel's server on the first
   * export. One object owns the start and both clients ask it.
   */
  @Test
  fun connection_isOneServerHoweverManyClientsOfTheSpaceThereAre() = runTest {
    val launcher = RecordingServerLauncher()
    val server = server(launcher)
    val kernels = PerRunningServer(server) { "kernel gateway for ${it.port}" }
    val exports = PerRunningServer(server) { "exporter for ${it.port}" }

    kernels.get()
    exports.get()
    kernels.get()

    assertEquals(1, launcher.startCount)
  }

  /** Two cells run at once would otherwise each see no server and each start one. */
  @Test
  fun connection_startsOneServerEvenWhenTwoCallersRaceForIt() = runTest {
    val launcher = RecordingServerLauncher()
    val server = server(launcher)

    val first = async { server.connection() }
    val second = async { server.connection() }
    first.await()
    second.await()

    assertEquals(1, launcher.startCount)
  }

  /**
   * A server that has stopped must not be handed out. The next ask starts a fresh one.
   */
  @Test
  fun connection_startsAFreshServerWhenThePreviousOneIsNoLongerRunning() = runTest {
    val launcher = RecordingServerLauncher(diesAfterFirstStart = true)
    val server = server(launcher)

    server.connection()
    server.connection()

    assertEquals(2, launcher.startCount)
  }

  /**
   * The generation is what tells a client that its cached connection belongs to a server that is
   * gone. Nothing else can: a relaunched `JupyterServerLauncher` reuses its token, so two
   * [ServerConnection]s can compare equal across a restart if the OS hands back the same port.
   */
  @Test
  fun connection_countsTheServerItStartedSoAClientCanTellAReplacementApart() = runTest {
    val server = server(RecordingServerLauncher(diesAfterFirstStart = true))

    val first = server.connection()
    val second = server.connection()

    assertNotEquals(first.generation, second.generation)
  }

  @Test
  fun connection_keepsOneGenerationWhileTheSameServerIsRunning() = runTest {
    val server = server(RecordingServerLauncher())

    assertEquals(server.connection().generation, server.connection().generation)
  }

  @Test
  fun connection_surfacesAServerThatWillNotStart() = runTest {
    val server = server(RecordingServerLauncher(failWith = IllegalStateException("port in use")))

    val failure = runCatching { server.connection() }

    assertTrue("expected the failure to surface, got $failure", failure.isFailure)
  }

  /** The app was silent when the first real-kernel run produced nothing; this is why. */
  @Test
  fun connection_reportsEachStageItReachedSoAFailureNamesOne() = runTest {
    server(RecordingServerLauncher()).connection()

    val stages = recordingLog.stages
    assertTrue("expected the server url to be logged, got $stages", stages.any { it.contains("127.0.0.1:8888") })
  }

  @Test
  fun connection_logsTheStageItFailedAtRatherThanFailingSilently() = runTest {
    val server = server(RecordingServerLauncher(failWith = IllegalStateException("port in use")))

    runCatching { server.connection() }

    assertTrue("expected the failing stage to be logged", recordingLog.failures.isNotEmpty())
  }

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

  /** What lets the home say Running: the start is reported, not inferred later by asking. */
  @Test
  fun connection_reportsTheSpaceRunningOnceItsServerHasStarted() = runTest {
    server(RecordingServerLauncher()).connection()

    assertEquals(listOf(true), reported)
  }

  /**
   * A server that stops itself when idle is reported stopped by its own exit - nothing asked it
   * to stop, so nothing else could know.
   */
  @Test
  fun connection_reportsTheSpaceStoppedWhenItsServerProcessExits() = runTest {
    val launcher = RecordingServerLauncher()
    server(launcher).connection()

    launcher.exit()
    runCurrent()

    assertEquals(listOf(true, false), reported)
  }

  /** A Space pre-starts its default kernel once its server is up (ADR-0080). */
  @Test
  fun connection_prestartsOneSpareKernelOnTheServerItJustStarted() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare-${it.port}", "python3") })

    repeat(2) { server.connection() }

    assertEquals(BareKernel("spare-8888", "python3"), server.claimSpareKernel())
    assertEquals(1, prestarts)
    assertEquals("spare-8888", recordingLog.fieldsOf(KernelLog.SPARE_STARTED)["kernelId"])
  }

  /** At most one spare per running Space, so a second session starts its kernel by name. */
  @Test
  fun claimSpareKernel_handsTheSpareOutOnce() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()

    server.claimSpareKernel()

    assertNull(server.claimSpareKernel())
  }

  /** A claim that the spare does not suit leaves it for a session it does. */
  @Test
  fun claimSpareKernel_leavesASpareItsCallerDoesNotAccept() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()

    assertNull(server.claimSpareKernel { it.kernelName == "julia" })
    assertEquals("spare", server.claimSpareKernel()?.kernelId)
  }

  /**
   * A session that cannot bind the spare is the spare's last chance: from here nothing in the app
   * knows the kernel except `SpaceServer`, and no stop addresses it. It is ended rather than left
   * to the server's cull, which cannot tell a spare nobody will use from one a later root document
   * could still bind (ADR-0214).
   */
  @Test
  fun retireSpare_endsTheKernelTheFirstSessionDidNotBind() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()
    runCurrent()

    server.retireSpare()
    runCurrent()

    assertEquals(listOf(BareKernel("spare", "python3")), retiredSpares)
    assertEquals("spare", recordingLog.fieldsOf(KernelLog.SPARE_RETIRED)["kernelId"])
  }

  /** One settlement per spare: a later session starts its kernel by name. */
  @Test
  fun retireSpare_handsOutNothingToALaterSession() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()
    runCurrent()

    server.retireSpare()
    runCurrent()

    assertNull(server.claimSpareKernel())
  }

  /**
   * A claim and a retirement are the two possible ends of one spare, never both: whichever takes it
   * out first decides, and the other finds nothing. A session that loses the race starts its own
   * kernel, which is the cost of a spare, not a failure.
   */
  @Test
  fun claimSpareKernel_andRetireSpare_leaveExactlyOneOutcome() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { BareKernel("spare", "python3") })
    server.connection()

    val claim = async { server.claimSpareKernel() }
    val retire = async { server.retireSpare() }
    runCurrent()
    val claimed = claim.await()
    retire.await()

    val claimedIt = claimed != null
    val retiredIt = retiredSpares.size == 1
    assertTrue(
      "exactly one settlement, got claimed=$claimed and retirements=${retiredSpares.size}",
      claimedIt != retiredIt,
    )
  }

  /** A spare still starting is waited out and then ended, not cancelled into an orphaned kernel. */
  @Test
  fun retireSpare_waitsForAStartingSpareAndEndsIt() = runTest {
    val spareStarted = CompletableDeferred<BareKernel>()
    val server = server(RecordingServerLauncher(), prestart = { spareStarted.await() })
    server.connection()
    runCurrent()

    server.retireSpare()
    runCurrent()
    assertEquals(emptyList<BareKernel>(), retiredSpares)

    spareStarted.complete(BareKernel("spare", "python3"))
    runCurrent()

    assertEquals(listOf(BareKernel("spare", "python3")), retiredSpares)
  }

  /** Nothing to end is the normal second session, not a failure. */
  @Test
  fun retireSpare_isNothingWhenNoSpareIsLeft() = runTest {
    val server = server(RecordingServerLauncher())
    server.connection()

    server.retireSpare()
    runCurrent()

    assertEquals(emptyList<BareKernel>(), retiredSpares)
  }

  /** A spare is an optimisation, never a reason for a start or a session to fail. */
  @Test
  fun claimSpareKernel_isNothingWhenThePrestartFailed() = runTest {
    val server = server(RecordingServerLauncher(), prestart = { throw KernelLifecycleException("HTTP 500") })

    server.connection()

    assertNull(server.claimSpareKernel())
    assertEquals(listOf(KernelLog.SPARE_FAILED), recordingLog.failures)
  }

  /** The start never waits on its spare: the kernel's own start runs while the user walks. */
  @Test
  fun connection_doesNotWaitForTheSpareToStart() = runTest {
    val spareStarted = CompletableDeferred<BareKernel>()
    val server = server(RecordingServerLauncher(), prestart = { spareStarted.await() })

    server.connection()
    val claim = async { server.claimSpareKernel() }
    runCurrent()
    spareStarted.complete(BareKernel("spare", "python3"))

    assertEquals("spare", claim.await()?.kernelId)
  }

  /** A replaced server's spare died with it; the new server gets its own. */
  @Test
  fun connection_prestartsAFreshSpareForAReplacementServer() = runTest {
    val server = server(RecordingServerLauncher(diesAfterFirstStart = true), prestart = {
      BareKernel("spare-$prestarts", "python3")
    })

    server.connection()
    runCurrent() // the first server's spare starts before that server is replaced
    server.connection()

    assertEquals("spare-2", server.claimSpareKernel()?.kernelId)
    assertNull(server.claimSpareKernel())
  }

  @Test
  fun claimSpareKernel_isNothingWhenTheSpaceHasNoPrestart() = runTest {
    val server = server(RecordingServerLauncher())

    server.connection()

    assertNull(server.claimSpareKernel())
  }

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

  /** A cancelled spare is the server it belonged to going away, not a spare that failed. */
  @Test
  fun connection_cancellingAReplacedServersSpareIsNotASpareFailure() = runTest {
    val spareStarted = CompletableDeferred<BareKernel>()
    val server = server(RecordingServerLauncher(diesAfterFirstStart = true), prestart = { spareStarted.await() })
    server.connection()
    runCurrent() // the first server's spare starts, and stays starting

    server.connection() // its replacement cancels it
    runCurrent()

    assertEquals(emptyList<String>(), recordingLog.failures)
  }

  private val installedThenStarted = mutableListOf<String>()
  private val recordingLog = RecordingSpaceLifecycleLog()
  private val reported = mutableListOf<Boolean>()
  private val retiredSpares = mutableListOf<BareKernel>()
  private var prestarts = 0

  private fun TestScope.server(
    launcher: RecordingServerLauncher,
    prestart: (suspend (ServerConnection) -> BareKernel)? = null,
    retire: (suspend (ServerConnection, BareKernel) -> Unit)? = null,
  ) = SpaceServer(
    space = SPACE,
    installSpace = { installedThenStarted += "install" },
    launcher = launcher,
    watchScope = backgroundScope,
    reportRunning = { reported += it },
    log = recordingLog,
    spareKernel = prestart?.let { start ->
      SpareKernelLifecycle(
        start = { connection ->
          prestarts++
          start(connection)
        },
        shutdown = { connection, kernel ->
          retiredSpares += kernel
          retire?.invoke(connection, kernel)
        },
      )
    },
  )

  private inner class RecordingServerLauncher(
    private val failWith: Exception? = null,
    /** Simulates the first server process dying; the one started after it survives. */
    private val diesAfterFirstStart: Boolean = false,
    /** Holds [stop] open until [releaseStop] - the window a real stop's shutdown takes. */
    private val holdsStop: Boolean = false,
    /** Simulates a stop that outlived its timeout: the process is kept rather than reported gone. */
    private val survivesStop: Boolean = false,
  ) : ServerLauncher {
    var startCount = 0
      private set

    override suspend fun start(space: Space): ServerConnection {
      failWith?.let { throw it }
      installedThenStarted += "start"
      startCount++
      exited = CompletableDeferred() // a fresh process, which has not exited yet
      return ServerConnection(baseUrl = "http://127.0.0.1:8888/", port = 8888, token = "t")
    }

    var stopCount = 0
      private set

    private var exited = CompletableDeferred<Unit>()

    /** The process leaving on its own, as an idle server does. */
    fun exit() {
      exited.complete(Unit)
    }

    private val stopReleased = CompletableDeferred<Unit>()

    /** Lets a [holdsStop] launcher finish its stop. */
    fun releaseStop() {
      stopReleased.complete(Unit)
    }

    override suspend fun stop() {
      stopCount++
      if (holdsStop) stopReleased.await()
      if (survivesStop) return
      exit()
    }

    override fun isRunning(): Boolean = !exited.isCompleted &&
      startCount > when (diesAfterFirstStart) {
        true -> 1
        false -> 0
      }

    override suspend fun awaitExit() = exited.await()
  }

  private companion object {
    val SPACE = Space(id = "space-1", name = "One", kernels = emptyList())
  }
}
