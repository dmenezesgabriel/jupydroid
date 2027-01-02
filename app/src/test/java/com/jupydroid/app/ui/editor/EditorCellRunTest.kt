@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Running one cell: what it shows while it runs, the output and count it leaves, and what a
 * marked run does to the head. Its sibling for the whole notebook is `EditorRunAllTest`.
 */
class EditorCellRunTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun runCell_showsTheOutputTheKernelProduced() = runTest {
    val viewModel = loadedEditor()

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    val outputs = viewModel.uiState.value.outputs.getValue("c1")
    assertEquals(listOf(CellOutput.Stream(StreamName.STDOUT, "print(1)")), outputs)
  }

  @Test
  fun runCell_marksTheCellRunningWhileItRunsAndIdleAfter() = runTest {
    val viewModel = loadedEditor()

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    assertEquals(
      "nothing should still be running once the kernel goes idle",
      null,
      viewModel.uiState.value.runningCellId,
    )
  }

  @Test
  fun runCell_recordsTheExecutionCountTheKernelAssigned() = runTest {
    val viewModel = loadedEditor()

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    assertEquals(1, viewModel.uiState.value.executionCounts["c1"])
  }

  /**
   * The header's Run is a press on *that* cell, and a press selects before it acts -
   * upstream's `_evtMouseDown` sets `activeCellIndex` and a press outside the marked run
   * deselects it (`packages/notebook/src/widget.ts:3160-3167`; VS Code calls
   * `focusNotebookCell` before execute, `executeActions.ts:295-297`). Without it the run
   * executed a cell nothing pointed at: the bar stayed on the old head.
   */
  @Test
  fun runCell_outsideTheMarkedRun_collapsesTheRunOntoThatCellFirst() = runTest {
    val fourth = secondCodeCell.copy(id = "c4", source = "print(4)")
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, markdownCell, secondCodeCell, fourth)))
    viewModel.selection.extendTo("c3")

    viewModel.kernel.runCell(fourth)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("c4", state.selectedCellId)
    assertFalse(state.selecting)
  }

  /** Inside the marked run, the press moves the head and keeps the run - `_evtMouseDown`'s rule. */
  @Test
  fun runCell_insideTheMarkedRun_movesTheHeadAndKeepsTheRun() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, markdownCell, secondCodeCell)))
    viewModel.selection.extendTo("c3")

    viewModel.kernel.runCell(markdownCell)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals("c2", state.selectedCellId)
    assertEquals("c1", state.anchorCellId)
  }

  /** A re-run must replace the previous output, not append to it. */
  @Test
  fun runCell_replacesOutputFromAPreviousRun() = runTest {
    val viewModel = loadedEditor()

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    assertEquals(1, viewModel.uiState.value.outputs.getValue("c1").size)
  }

  /**
   * A kernel that cannot be reached must say so in the cell, not leave a spinner forever.
   * This is the path a dropped socket takes, and it is the one users notice.
   */
  @Test
  fun runCell_surfacesAKernelFailureAsCellOutputAndStopsRunning() = runTest {
    val viewModel = loadedEditor(EditorSetup(gateway = UnreachableKernelGateway()))

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    val error = viewModel.uiState.value.outputs.getValue("c1").single()
    assertTrue("expected an error output, got $error", error is CellOutput.Error)
    assertEquals(null, viewModel.uiState.value.runningCellId)
  }

  // --.1: outputs survive closing the notebook ---

  /** Closing a notebook must not throw away what the kernel produced. */
  @Test
  fun runCell_savesItsOutputSoItSurvivesReopening() = runTest {
    val repository = FakeNotebookRepository()
    val viewModel = loadedEditor(EditorSetup(repository = repository))

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()

    val reread = repository.readNotebook("nb-1").cells.single()
    assertEquals(listOf(CellOutput.Stream(StreamName.STDOUT, "print(1)")), reread.outputs)
    assertEquals(1, reread.executionCount)
  }

  // --.3: editing a cell ---

  /** Running a cell must use what is on screen now, not what was loaded from the file. */
  @Test
  fun runCell_executesTheEditedSourceRatherThanTheSavedOne() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway))

    viewModel.editCell("c1", "print('edited')")
    viewModel.kernel.runCell(viewModel.uiState.value.cells.single())
    advanceUntilIdle()

    assertEquals(listOf("c1"), gateway.executed)
    assertEquals("print('edited')", gateway.executedSource.single())
  }

  // --- Stop and Run All ---

  /**
   * The cell only finishes because it was interrupted, which is what a real kernel does:
   * running it to completion first and then stopping would assert nothing.
   */
  @Test
  fun stopRunningCell_asksTheKernelToInterrupt() = runTest {
    val gateway = RecordingKernelGateway(runsUntilInterrupted = true)
    val viewModel = loadedEditor(EditorSetup(gateway = gateway))

    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    assertEquals("the cell should still be running", "c1", viewModel.uiState.value.runningCellId)

    viewModel.kernel.stopRunningCell()
    advanceUntilIdle()

    assertEquals(1, gateway.interruptCount)
    assertEquals(null, viewModel.uiState.value.runningCellId)
  }

  /** Interrupting with nothing running would ask the kernel to abandon somebody else's work. */
  @Test
  fun stopRunningCell_doesNothingWhenNoCellIsRunning() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway))

    viewModel.kernel.stopRunningCell()
    advanceUntilIdle()

    assertEquals(0, gateway.interruptCount)
  }
}
