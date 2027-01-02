package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Space
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What a [NotebookKernelSession] reports when its kernel arrives, leaves or ends elsewhere. */
class NotebookKernelSessionReportingTest {
  private val space = Space(id = "base", name = "Base", kernels = emptyList())

  /**
   * **Every arrival and every departure is reported**, which is why the report lives on the setter
   * rather than at each call site - see [NotebookKernelSessionCallbacks.onConnectedChanged]. The
   * sequence a stale reconnect produces is the case a per-caller report would miss: the refusal
   * drops the session inside [NotebookKernelSession.reopeningIfStale], where no caller can see it,
   * and a notebook that went on claiming a kernel there would say *Idle* with no kernel at all.
   */
  @Test
  fun aStaleReconnectReportsTheKernelGoingAndComingBack() = runTest {
    val gateway = StaleSessionKernelGateway(refusals = 1)
    val reported = mutableListOf<Boolean>()
    val session =
      testSession(
        gateway,
        space,
        callbacks = testSessionCallbacks(onConnectedChanged = { reported += it }),
      ) { "Analysis.ipynb" }

    session.reopeningIfStale { open ->
      val events = gateway.execute(open, "c1", "2 + 2")
      events.toList()
    }

    assertEquals(listOf(true, false, true), reported)
  }

  /**
   * `SessionContext`'s answer to `session.disposed`: the session ended *elsewhere* - the Running
   * panel's shutdown, the server forgetting it - and the notebook holding it lands on No Kernel
   * rather than pointing at a session that is not there (`sessioncontext.tsx`'s `noKernelName`).
   */
  @Test
  fun endIfMatches_forgetsTheSessionAndReportsTheKernelGone() = runTest {
    val reported = mutableListOf<Boolean>()
    val session = testSession(
      StaleSessionKernelGateway(refusals = 0),
      space,
      callbacks = testSessionCallbacks(onConnectedChanged = { reported += it }),
    ) { "Analysis.ipynb" }
    val open = session.open()

    session.endIfMatches(open.serverSessionId)

    assertNull(session.opened)
    assertEquals(listOf(true, false), reported)
  }

  @Test
  fun endIfMatches_leavesASessionItIsNotAboutAlone() = runTest {
    val reported = mutableListOf<Boolean>()
    val session = testSession(
      StaleSessionKernelGateway(refusals = 0),
      space,
      callbacks = testSessionCallbacks(onConnectedChanged = { reported += it }),
    ) { "Analysis.ipynb" }
    session.open()

    session.endIfMatches("somebody else's")

    assertEquals(listOf(true), reported)
  }

  @Test
  fun endIfMatches_onNothingOpenReportsNothing() {
    val reported = mutableListOf<Boolean>()
    val session = testSession(
      StaleSessionKernelGateway(refusals = 0),
      space,
      callbacks = testSessionCallbacks(onConnectedChanged = { reported += it }),
    ) { "Analysis.ipynb" }

    session.endIfMatches("fake-session-base")

    assertEquals(emptyList<Boolean>(), reported)
  }

  @Test
  fun forgettingReportsTheKernelGone() = runTest {
    val reported = mutableListOf<Boolean>()
    val session = testSession(
      StaleSessionKernelGateway(refusals = 0),
      space,
      callbacks = testSessionCallbacks(onConnectedChanged = { reported += it }),
    ) { "Analysis.ipynb" }

    session.open()
    session.forget()

    assertEquals(listOf(true, false), reported)
  }
}
