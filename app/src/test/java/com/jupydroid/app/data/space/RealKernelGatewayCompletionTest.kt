package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Completion over the shared shell channel: the reply is matched to our request, an
 * execution's traffic passes through unread, and the session's socket is reused rather
 * than opened again.
 *
 * Split out of `RealKernelGatewayTest` once that file crossed the 500-line gate.
 */
class RealKernelGatewayCompletionTest {
  @Test
  fun complete_returnsTheMatchesAndTheRangeFromTheKernelsReply() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            listOf(KernelFrames.completeReply(it, listOf("print", "printf"), 4, 7))
          }),
          FakeKernelLifecycle(),
        ),
      )

    val result = gateway.complete(gateway.connect(SPACE, "Analysis.ipynb"), "x = pri", cursorOffset = 7)

    assertEquals(listOf("print", "printf"), result.matches.map { it.insert })
    assertEquals(4, result.replacedStart)
    assertEquals(7, result.replacedEnd)
  }

  /** The shell channel is shared, so a reply to another client must not be taken as ours. */
  @Test
  fun complete_waitsPastAReplyToSomebodyElsesRequest() = runTest {
    val gateway = RealKernelGateway(
      KernelSockets(
        ScriptedKernelSocketOpener(
          reply = { ours ->
            listOf(
              KernelFrames.completeReply("someone-else", listOf("wrong"), 0, 1),
              KernelFrames.completeReply(ours, listOf("print"), 0, 3),
            )
          },
        ),
        FakeKernelLifecycle(),
      ),
    )

    val result = gateway.complete(gateway.connect(SPACE, "Analysis.ipynb"), "pri", cursorOffset = 3)

    assertEquals(listOf("print"), result.matches.map { it.insert })
  }

  /** A completion asked for while a cell is running arrives after the execution's own frames. */
  @Test
  fun complete_ignoresTheExecutionTrafficItArrivesAmong() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            everyReplyKind(it)
          }),
          FakeKernelLifecycle(),
        ),
      )

    val result = gateway.complete(gateway.connect(SPACE, "Analysis.ipynb"), "pri", cursorOffset = 3)

    assertEquals(listOf("print"), result.matches.map { it.insert })
  }

  @Test
  fun complete_failsWhenTheSocketEndsBeforeTheReply() = runTest {
    val gateway = RealKernelGateway(
      KernelSockets(
        ScriptedKernelSocketOpener(
          reply = { emptyList() },
          endAfter = JupyterSocketEvent.Ended("connection reset", failed = true),
        ),
        FakeKernelLifecycle(),
      ),
    )

    val failure = runCatching { gateway.complete(gateway.connect(SPACE, "Analysis.ipynb"), "pri", cursorOffset = 3) }

    assertTrue("expected the request to fail, got $failure", failure.isFailure)
  }

  @Test
  fun complete_reusesTheSessionSocketRatherThanOpeningAnother() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { everyReplyKind(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    gateway.execute(session, "cell-1", "2 + 2").toList()
    gateway.complete(session, "pri", cursorOffset = 3)

    assertEquals(1, opener.openCount)
  }

  private companion object {
    val SPACE = Space(id = "base", name = "Base", kernels = emptyList())
  }
}
