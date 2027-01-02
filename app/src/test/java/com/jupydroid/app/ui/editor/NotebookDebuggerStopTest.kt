@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.domain.model.DebugStop
import com.jupydroid.app.domain.port.DebugEvent
import com.jupydroid.app.domain.port.SteppingCommand
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * A stop and what it carries: the line from the top stack frame, the chain from there through the
 * scopes to the variables, the stepping that resolves it, and the clear that resets it.
 */
class NotebookDebuggerStopTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * Stop detection: a `Stopped` debug event resolves to the kernel's own top stack
   * frame's line - `Stopped` alone carries only a thread id, not a line - and reaches
   * [EditorUiState.stoppedAt] for as long as [NotebookDebugger.watchForStop] is being collected.
   */
  @Test
  fun watchForStopReflectsAStoppedEventsLineFromTheTopStackFrame() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()

    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    assertEquals(
      DebugStop(cellId = codeCell.id, line = 1, threadId = 7),
      viewModel.uiState.value.stoppedAt,
    )
    watcher.cancel()
  }

  @Test
  fun watchForStopClearsOnAContinuedEvent() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    fake.emit(session, DebugEvent.Continued)
    advanceUntilIdle()

    assertNull(viewModel.uiState.value.stoppedAt)
    assertNull(viewModel.uiState.value.debugStack)
    watcher.cancel()
  }

  /**
   * A `Stopped` event chains `stackTrace -> scopes -> variables` **for the top
   * frame only** (JupyterLab's own default selection on a fresh stop,
   * `packages/debugger/src/panels/callstack/model.ts:31-44`), grouping variables by the scope
   * they came from rather than flattening them into one list.
   */
  @Test
  fun watchForStopChainsStackTraceThenScopesThenVariablesForTheTopFrame() = runTest {
    val fake =
      FakeKernelDebugger().apply {
        stackFramesToReturn = listOf(topFrame, innerFrame)
        scopesToReturn = listOf(localsScope)
        variablesByReference = mapOf(201 to localsVariables)
      }
    val recorder = RecordingKernelDebugger(fake)
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = recorder))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()

    fake.emit(session, DebugEvent.Stopped(threadId = 9))
    advanceUntilIdle()

    assertEquals(listOf("stackTrace", "scopes", "variables"), recorder.calls)
    assertEquals(listOf(5), recorder.scopesRequestedForFrame)
    assertEquals(listOf(201), recorder.variablesRequestedForReference)
    assertEquals(expectedDebugStack, viewModel.uiState.value.debugStack)
    watcher.cancel()
  }

  /** The stop reaches [EditorUiState.stoppedAt] while the run it belongs to is still in flight. */
  @Test
  fun aRunReflectsAStopThatArrivesWhileTheCellIsExecuting() = runTest {
    val fake = FakeKernelDebugger()
    val gateway = RecordingKernelGateway(runsUntilInterrupted = true)
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell), debugger = fake))
    viewModel.debugger.toggle(codeCell.id, line = 1)

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    fake.emit(runningSession, DebugEvent.Stopped(threadId = 3))
    advanceUntilIdle()

    assertEquals(
      DebugStop(cellId = codeCell.id, line = 1, threadId = 3),
      viewModel.uiState.value.stoppedAt,
    )
  }

  /**
   * Nothing is stopped, so there is no thread to send a step/continue command
   * for - mirrors [NotebookCellRuns.stopRunningCell]'s own "no-op when the precondition isn't
   * met" shape for Interrupt.
   */
  @Test
  fun stepDoesNothingWhenNothingIsStopped() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))

    viewModel.debugger.step(SteppingCommand.NEXT)

    assertTrue(fake.stepRequests.isEmpty())
  }

  /** Sends the stopped thread's own id, for whichever command the toolbar asked for. */
  @Test
  fun stepSendsTheStoppedThreadsCommandToTheKernel() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    viewModel.debugger.step(SteppingCommand.STEP_IN)

    assertEquals(listOf(7 to SteppingCommand.STEP_IN), fake.stepRequests)
    watcher.cancel()
  }

  /**
   * Disables the toolbar for the length of the round trip - a second tap before the kernel
   * reports where it landed would send a stale command for a stop it has already left.
   */
  @Test
  fun stepMarksSteppingUntilTheNextEventResolves() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    viewModel.debugger.step(SteppingCommand.CONTINUE)
    assertTrue(viewModel.uiState.value.stepping)

    fake.emit(session, DebugEvent.Continued)
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.stepping)
    watcher.cancel()
  }

  /**
   * Terminate restarts the kernel, which tears debugpy's own state down with
   * it - the debugger's own idea of "stopped" must go with it too, or the toolbar and the
   * stopped-line wash would keep naming a stop that no longer exists on a fresh kernel.
   */
  @Test
  fun clearStopResetsStoppedAtDebugStackAndStepping() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    viewModel.debugger.clearStop()

    assertNull(viewModel.uiState.value.stoppedAt)
    assertNull(viewModel.uiState.value.debugStack)
    assertFalse(viewModel.uiState.value.stepping)
    watcher.cancel()
  }

  /**
   * The toolbar's own entry point: [NotebookKernel.step] (through [NotebookCellRuns.step]) reaches
   * the same [NotebookDebugger.step] the tests above cover directly - proving the wiring, not the
   * behavior a second time.
   */
  @Test
  fun kernelStepReachesTheDebuggerForARunThatIsStoppedMidExecution() = runTest {
    val fake = FakeKernelDebugger()
    val gateway = RecordingKernelGateway(runsUntilInterrupted = true)
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell), debugger = fake))
    viewModel.debugger.toggle(codeCell.id, line = 1)
    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    fake.emit(runningSession, DebugEvent.Stopped(threadId = 3))
    advanceUntilIdle()

    viewModel.kernel.step(SteppingCommand.NEXT)
    advanceUntilIdle()

    assertEquals(listOf(3 to SteppingCommand.NEXT), fake.stepRequests)
  }
}
