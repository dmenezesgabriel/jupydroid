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
 * The kernel a Space pre-starts when its server comes up (ADR-0080), and the two ends a
 * spare can meet: claimed by one session, or retired when the first session could not
 * bind it (ADR-0214). A spare is an optimisation, so a spare that fails never fails a
 * start or a session.
 *
 * Split out of `SpaceServerTest` once that file crossed the 500-line file-length gate.
 */
class SpaceServerSpareKernelTest : SpaceServerFixture() {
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
}
