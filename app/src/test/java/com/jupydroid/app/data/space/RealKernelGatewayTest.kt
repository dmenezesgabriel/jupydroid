package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.port.KernelEvent
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelGatewayContract
import com.jupydroid.app.mimeBundleOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/** The real gateway owes the same contract as the fake, plus the protocol's own rules. */
class RealKernelGatewayTest : KernelGatewayContract() {
  override fun gateway(): KernelGateway = RealKernelGateway(
    KernelSockets(
      ScriptedKernelSocketOpener(reply = {
        everyReplyKind(it)
      }),
      FakeKernelLifecycle(),
    ),
  )

  @Test
  fun execute_streamsTheKernelsOutputInOrder() = runTest {
    val events = runCell { KernelFrames.successfulExecution(it, text = "4") }

    assertEquals(
      listOf(
        KernelEvent.ExecutionCount("cell-1", 1),
        KernelEvent.Output("cell-1", CellOutput.ExecuteResult(mimeBundleOf("text/plain" to "4"), 1)),
        KernelEvent.Idle,
      ),
      events,
    )
  }

  /**
   * The completion rule, which is the whole reason this class is not "finish on idle":
   * idle alone must not end the execution, or output still in flight is dropped.
   */
  @Test
  fun execute_doesNotFinishOnIdleAloneWithoutTheReply() = runTest {
    val events = runCell { parent ->
      listOf(
        KernelFrames.idle(parent),
        KernelFrames.stream(parent, "arrived after idle"),
        KernelFrames.executeReply(parent),
      )
    }

    val streamed = events.filterIsInstance<KernelEvent.Output>().map { it.output }
    assertTrue("output after idle must survive, got $events", streamed.any { it is CellOutput.Stream })
    assertEquals(KernelEvent.Idle, events.last())
  }

  @Test
  fun execute_doesNotFinishOnTheReplyAloneWithoutIdle() = runTest {
    val events = runCell { parent ->
      listOf(
        KernelFrames.executeReply(parent),
        KernelFrames.stream(parent, "still coming"),
        KernelFrames.idle(parent),
      )
    }

    assertEquals(KernelEvent.Idle, events.last())
    assertTrue(events.filterIsInstance<KernelEvent.Output>().isNotEmpty())
  }

  /** Two notebooks share a kernel: another cell's traffic must not appear as ours. */
  @Test
  fun execute_ignoresFramesBelongingToAnotherRequest() = runTest {
    val events = runCell { parent ->
      listOf(KernelFrames.stream("someone-else", "not ours")) + KernelFrames.successfulExecution(parent)
    }

    val streamed = events.filterIsInstance<KernelEvent.Output>().map { it.output }
    assertTrue("another request's output leaked in: $streamed", streamed.none { it is CellOutput.Stream })
  }

  @Test
  fun execute_opensTheSocketForTheSessionsKernel() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    gateway.execute(session, "cell-1", "2 + 2").toList()

    assertEquals(session.kernelId, opener.openedKernelId)
    assertEquals(session.id, opener.openedSessionId)
  }

  /** A socket per cell means a WebSocket handshake on every run, and a connection count that churns. */
  @Test
  fun execute_reusesOneSocketAcrossEveryCellInTheSession() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    repeat(3) { gateway.execute(session, "cell-$it", "2 + 2").toList() }

    assertEquals(1, opener.openCount)
    assertTrue("a finished cell must not close the session's socket", !opener.closed)
  }

  /** Two sessions are two kernels; sharing a socket between them would cross their traffic. */
  @Test
  fun execute_givesEachSessionItsOwnSocket() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))

    gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2").toList()
    gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2").toList()

    assertEquals(2, opener.openCount)
  }

  /** The flow is cold: collecting it twice must run the cell twice, not finish instantly. */
  @Test
  fun execute_canBeCollectedTwiceAndRunsTheCellEachTime() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            KernelFrames.successfulExecution(it)
          }),
          FakeKernelLifecycle(),
        ),
      )
    val cell = gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2")

    assertEquals(cell.toList(), cell.toList())
    assertEquals(KernelEvent.Idle, cell.toList().last())
  }

  /** A dropped socket must fail the cell, not quietly complete it as producing nothing. */
  @Test
  fun execute_failsWhenTheSocketEndsMidExecution() = runTest {
    val opener = ScriptedKernelSocketOpener(
      reply = { listOf(KernelFrames.stream(it, "partial")) },
      endAfter = JupyterSocketEvent.Ended("connection reset", failed = true),
    )
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))

    val failure = runCatching { gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2").toList() }

    assertTrue("expected the flow to fail, got $failure", failure.isFailure)
    assertTrue("reason must survive", failure.exceptionOrNull()?.message?.contains("connection reset") == true)
  }

  /** A socket closing cleanly after a finished execution is not an error. */
  @Test
  fun execute_completesNormallyWhenTheSocketClosesAfterIdle() = runTest {
    val opener = ScriptedKernelSocketOpener(
      reply = { KernelFrames.successfulExecution(it) },
      endAfter = JupyterSocketEvent.Ended("closed: 1000 ", failed = false),
    )
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))

    val events = gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2").toList()

    assertEquals(KernelEvent.Idle, events.last())
  }

  /**
   * `kernel.reconnect()`'s act without the button: a socket that ended between runs is not the
   * session's socket anymore, so the next ask opens a fresh one rather than `send`ing on a dead
   * one - OkHttp returns false there and no frame ever comes back, which is a run that waits
   * for ever.
   */
  @Test
  fun execute_reopensASocketThatEndedBetweenRuns() = runTest {
    val opener = ScriptedKernelSocketOpener(
      reply = { KernelFrames.successfulExecution(it) },
      endAfter = JupyterSocketEvent.Ended("connection reset", failed = true),
    )
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    gateway.execute(session, "cell-1", "2 + 2").toList()
    val events = withTimeoutOrNull(3.seconds) { gateway.execute(session, "cell-2", "2 + 2").toList() }

    assertTrue("the second run hung on the dead socket (${opener.openCount} socket(s) opened)", events != null)
    assertEquals(2, opener.openCount)
    assertEquals(KernelEvent.Idle, events!!.last())
  }

  private suspend fun runCell(script: (String) -> List<String>): List<KernelEvent> {
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = script), FakeKernelLifecycle()))
    return gateway.execute(gateway.connect(SPACE, "Analysis.ipynb"), "cell-1", "2 + 2").toList()
  }
}
