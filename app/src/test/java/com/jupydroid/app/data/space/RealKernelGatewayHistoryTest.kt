package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The history a kernel reports: the tail of the raw inputs, read off the reply and
 * matched to our request, empty for a kernel that has run nothing, and a failure when the
 * socket ends first.
 *
 * Split out of `RealKernelGatewayTest` once that file crossed the 500-line gate.
 */
class RealKernelGatewayHistoryTest {
  @Test
  fun executionHistory_readsTheInputsOutOfTheReply() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            listOf(KernelFrames.historyReply(it, listOf("x = 1", "x + 1")))
          }),
          FakeKernelLifecycle(),
        ),
      )

    val history = gateway.executionHistory(gateway.connect(SPACE, "Analysis.ipynb"), entries = 10)

    assertEquals(listOf("x = 1", "x + 1"), history)
  }

  /**
   * The reference's request, transcribed: the **tail** of the raw inputs, without their outputs
   * (`packages/notebook/src/history.ts:402-409`).
   *
   * Asserted on the frame rather than on the answer, because the shipped kernel branches on all
   * three: `raw` and `output` are passed straight to `get_tail`, and any `hist_access_type` other
   * than the three it knows returns an empty list rather than an error
   * (`ipykernel/ipkernel.py:612-645` in the shipped rootfs).
   */
  @Test
  fun executionHistory_asksForTheTailOfTheRawInputsWithoutTheirOutputs() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { listOf(KernelFrames.historyReply(it, listOf("x = 1"))) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))

    gateway.executionHistory(gateway.connect(SPACE, "Analysis.ipynb"), entries = 20)

    val request = opener.sent.single { """"msg_type":"history_request"""" in it }
    assertTrue("must ask for the tail, got $request", """"hist_access_type":"tail"""" in request)
    assertTrue("must ask for raw inputs, got $request", """"raw":true""" in request)
    assertTrue("must not ask for outputs, got $request", """"output":false""" in request)
    assertTrue("must carry the batch size, got $request", """"n":20""" in request)
  }

  /** The shell channel is shared, so a reply to another client must not be taken as ours. */
  @Test
  fun executionHistory_waitsPastAReplyToSomebodyElsesRequest() = runTest {
    val gateway = RealKernelGateway(
      KernelSockets(
        ScriptedKernelSocketOpener(
          reply = { ours ->
            listOf(
              KernelFrames.historyReply("someone-else", listOf("not ours")),
              KernelFrames.historyReply(ours, listOf("ours")),
            )
          },
        ),
        FakeKernelLifecycle(),
      ),
    )

    val history = gateway.executionHistory(gateway.connect(SPACE, "Analysis.ipynb"), entries = 10)

    assertEquals(listOf("ours"), history)
  }

  /** A kernel that has run nothing has an empty history, which is an answer rather than a failure. */
  @Test
  fun executionHistory_isEmptyForAKernelThatHasRunNothing() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            listOf(KernelFrames.historyReply(it, emptyList()))
          }),
          FakeKernelLifecycle(),
        ),
      )

    assertEquals(emptyList<String>(), gateway.executionHistory(gateway.connect(SPACE, "Analysis.ipynb"), 10))
  }

  @Test
  fun executionHistory_failsWhenTheSocketEndsBeforeTheReply() = runTest {
    val gateway = RealKernelGateway(
      KernelSockets(
        ScriptedKernelSocketOpener(
          reply = { emptyList() },
          endAfter = JupyterSocketEvent.Ended("connection reset", failed = true),
        ),
        FakeKernelLifecycle(),
      ),
    )

    val failure = runCatching { gateway.executionHistory(gateway.connect(SPACE, "Analysis.ipynb"), 10) }

    assertTrue("expected the request to fail, got $failure", failure.isFailure)
  }

  private companion object {
    val SPACE = Space(id = "base", name = "Base", kernels = emptyList())
  }
}
