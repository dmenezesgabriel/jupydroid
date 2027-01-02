@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.domain.model.Breakpoint
import com.jupydroid.app.domain.port.BreakpointRequest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The debugger's handshake with the kernel: what `startSession` sends in order, what it marks
 * from the reply, when Run arms it, and what a session that was disarmed sends afterwards.
 */
class NotebookDebuggerSessionTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * The handshake itself: what a cell about to run under the debugger sends, in the
   * order DAP requires - attach before dumpCell, dumpCell before the setBreakpoints it names a
   * source for, setBreakpoints before configurationDone tells the kernel setup is finished.
   */
  @Test
  fun startSessionSendsTheHandshakeInOrderWhenTheCellCarriesABreakpoint() = runTest {
    val recorder = RecordingKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = recorder))
    viewModel.debugger.toggle(codeCell.id, line = 2)

    viewModel.debugger.startSession(session, codeCell)

    assertEquals(listOf("attach", "dumpCell", "setBreakpoints", "configurationDone"), recorder.calls)
  }

  @Test
  fun startSessionSendsNothingWhenTheCellCarriesNoBreakpoint() = runTest {
    val recorder = RecordingKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = recorder))

    viewModel.debugger.startSession(session, codeCell)

    assertTrue(recorder.calls.isEmpty())
  }

  @Test
  fun startSessionMarksTheBreakpointVerifiedFromTheKernelsReply() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = RecordingKernelDebugger()))
    viewModel.debugger.toggle(codeCell.id, line = 2)

    viewModel.debugger.startSession(session, codeCell)

    assertEquals(
      listOf(Breakpoint(line = 2, verified = true, codeId = "/fake/debug-cells/cell-0.py")),
      viewModel.uiState.value.breakpointsByCellId[codeCell.id],
    )
  }

  /**
   * Wired into Run: a cell's debug session is armed **before** it executes - proved by
   * blocking `attach` and finding the kernel has not been asked to run anything yet.
   */
  @Test
  fun runCellArmsBreakpointsBeforeItExecutes() = runTest {
    val gateway = RecordingKernelGateway()
    val debugger = BlockingAttachKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell), debugger = debugger))
    viewModel.debugger.toggle(codeCell.id, line = 1)

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    assertTrue("execute must wait for the debug session to attach", gateway.executed.isEmpty())

    debugger.letAttachProceed()
    advanceUntilIdle()

    assertEquals(listOf(codeCell.id), gateway.executed)
  }

  /**
   * A cell with no breakpoint runs without ever attaching a debug session - [startSession]'s own
   * early return still holds once Run calls it, so an ordinary run pays no extra round trip.
   */
  @Test
  fun runCellNeverAttachesWhenTheCellCarriesNoBreakpoint() = runTest {
    val gateway = RecordingKernelGateway()
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell), debugger = fake))

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    assertEquals(listOf(codeCell.id), gateway.executed)
    assertTrue(fake.attachedSessions.isEmpty())
  }

  /**
   * The crash a tablet Maestro run found: `startSession` used to answer
   * `Unit`, so [NotebookCellRuns] launched [NotebookDebugger.watchForStop] for *every* run
   * regardless of whether a debug session ever attached - and the real adapter's `events` throws
   * for a session that was never `attach`ed, crashing the app on the ordinary case, a cell with
   * no breakpoint at all. `startSession` now reports whether it attached, so the caller can skip
   * watching when it did not.
   */
  @Test
  fun startSessionReportsFalseWhenTheCellCarriesNoBreakpoint() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell)))

    assertFalse(viewModel.debugger.startSession(session, codeCell))
  }

  @Test
  fun startSessionReportsTrueWhenTheCellCarriesABreakpoint() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = RecordingKernelDebugger()))
    viewModel.debugger.toggle(codeCell.id, line = 2)

    assertTrue(viewModel.debugger.startSession(session, codeCell))
  }

  /**
   * [ThrowsIfUnattachedKernelDebugger] mirrors the real adapter's contract - `events` throws for a
   * session [NotebookDebugger.startSession] never attached. A cell with no breakpoint must never
   * reach it: this is the same regression the two tests above cover from `startSession`'s own
   * side, proved here from [NotebookCellRuns]'s - the run must still complete, not merely return a
   * boolean nobody acted on.
   */
  @Test
  fun runCellNeverWatchesForStopWhenTheCellCarriesNoBreakpoint() = runTest {
    val gateway = RecordingKernelGateway()
    val debugger = ThrowsIfUnattachedKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell), debugger = debugger))

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    assertEquals(listOf(codeCell.id), gateway.executed)
  }

  /**
   * debugpy keeps a breakpoint paused in its own memory until told otherwise,
   * so disarming the only breakpoint a cell ever had must still send a **clearing**
   * `setBreakpoints` next run - skipping the handshake entirely (as an always-empty cell does)
   * would leave a real kernel's own stale breakpoint armed forever, hanging every future run of
   * that cell with nothing in this app's own state saying why. Reproduced live on the tablet
   * before this test was written: disarming a verified breakpoint and re-running the cell threw
   * `DebugRequestFailedException: … "Session is already started"` on a kernel that had debugged it
   * before, and hung indefinitely (a real, unobserved `stopped` event) on one that hadn't yet
   * re-attached this session.
   */
  @Test
  fun startSessionStillAttachesOnceDisarmedAfterBeingArmedBefore() = runTest {
    val recorder = RecordingKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = recorder))
    viewModel.debugger.toggle(codeCell.id, line = 2)
    viewModel.debugger.startSession(session, codeCell)
    viewModel.debugger.toggle(codeCell.id, line = 2)

    val attached = viewModel.debugger.startSession(session, codeCell)

    assertTrue("a cell that ever had a breakpoint must still attach to clear it", attached)
    assertEquals(2, recorder.calls.count { it == "attach" })
  }

  @Test
  fun startSessionSendsAnEmptySetBreakpointsOnceDisarmed() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    viewModel.debugger.toggle(codeCell.id, line = 2)
    viewModel.debugger.startSession(session, codeCell)
    viewModel.debugger.toggle(codeCell.id, line = 2)

    viewModel.debugger.startSession(session, codeCell)

    assertEquals(emptyList<BreakpointRequest>(), fake.breakpointsByCodeId.values.last())
  }
}
