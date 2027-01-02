@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.domain.model.DebugStack
import com.jupydroid.app.domain.model.DebugStop
import com.jupydroid.app.domain.port.DebugEvent
import com.jupydroid.app.domain.port.DebugVariable
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * The frames a stop carries: expanding one variable's children, selecting a frame on the stack,
 * and the line the gutter reads for the stopped cell alone.
 */
class NotebookDebuggerFramesTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * A compound variable's `variablesReference` fetches its children off the
   * same stopped session [step] already resumes on - the debugger's own bookkeeping, not a fresh
   * argument the panel would otherwise have no way to supply.
   */
  @Test
  fun expandFetchesAVariablesReferencesChildrenOnTheStoppedSession() = runTest {
    val fake = FakeKernelDebugger().apply { variablesByReference = mapOf(9 to listOf(childVariable)) }
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()

    val children = viewModel.debugger.expand(9)

    assertEquals(listOf(childVariable), children)
    watcher.cancel()
  }

  @Test
  fun expandReturnsNothingWhenNothingIsStopped() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell)))

    assertEquals(emptyList<DebugVariable>(), viewModel.debugger.expand(9))
  }

  /**
   * Tapping a frame other than the top one re-chains `scopes -> variables` for *that* frame's own
   * id - the gap [DebugStack]'s own doc had named.
   */
  @Test
  fun selectFrameAsksTheKernelForTheTappedFramesOwnScopes() = runTest {
    val fake = twoFrameFake()
    val recorder = RecordingKernelDebugger(fake)
    val (viewModel, watcher) = stoppedAtInnerFrame(fake, recorder)
    recorder.scopesRequestedForFrame.clear()

    viewModel.debugger.selectFrame(innerFrame.id)

    assertEquals(listOf(innerFrame.id), recorder.scopesRequestedForFrame)
    watcher.cancel()
  }

  /** The stopped-line wash and the panel's variables both move to the tapped frame's own answer. */
  @Test
  fun selectFrameMovesTheStoppedLineAndVariablesToTheTappedFrame() = runTest {
    val (viewModel, watcher) = stoppedAtInnerFrame(twoFrameFake())

    viewModel.debugger.selectFrame(innerFrame.id)

    val expectedStop = DebugStop(cellId = codeCell.id, line = innerFrame.line, threadId = 9)
    assertEquals(expectedStop, viewModel.uiState.value.stoppedAt)
    assertEquals(expectedDebugStack, viewModel.uiState.value.debugStack)
    watcher.cancel()
  }

  @Test
  fun selectFrameDoesNothingWhenNothingIsStopped() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))

    viewModel.debugger.selectFrame(5)

    assertNull(viewModel.uiState.value.stoppedAt)
    assertNull(viewModel.uiState.value.debugStack)
  }

  /** A tap naming a frame outside the current stack is ignored rather than clearing the stop. */
  @Test
  fun selectFrameDoesNothingForAFrameIdOutsideTheCurrentStack() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()
    fake.emit(session, DebugEvent.Stopped(threadId = 7))
    advanceUntilIdle()
    val before = viewModel.uiState.value

    viewModel.debugger.selectFrame(999)

    assertEquals(before.stoppedAt, viewModel.uiState.value.stoppedAt)
    assertEquals(before.debugStack, viewModel.uiState.value.debugStack)
    watcher.cancel()
  }

  /** [EditorUiState.stoppedLineOf] is what the gutter reads - scoped to its own cell. */
  @Test
  fun stoppedLineOfNamesOnlyTheStoppedCell() = runTest {
    val fake = FakeKernelDebugger()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell), debugger = fake))
    val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
    advanceUntilIdle()

    fake.emit(session, DebugEvent.Stopped(threadId = 1))
    advanceUntilIdle()

    assertEquals(1, viewModel.uiState.value.stoppedLineOf(codeCell.id))
    assertNull(viewModel.uiState.value.stoppedLineOf(secondCodeCell.id))
    watcher.cancel()
  }
}
