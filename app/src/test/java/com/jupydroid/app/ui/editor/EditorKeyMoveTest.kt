package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Command-mode keys that move the head: `j`, `shift+j`, `ctrl+a` and the arrow that collapses a
 * heading, each counting as a key move so the strip can read it.
 */
class EditorKeyMoveTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * The cursor chords reach their commands through `notebookKey` - the one door
   * `onPreviewKeyEvent` calls once `notebookChord` has named the intent.
   */
  @Test
  fun notebookKey_j_movesTheHeadAndCountsTheKeyMove() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, markdownCell, secondCodeCell)))

    viewModel.notebookKey(NotebookChordIntent.SelectBelow, FocusedCellInput())

    val state = viewModel.uiState.value
    assertEquals("c2", state.selectedCellId)
    assertEquals(1, state.headMovesByKey)
  }

  /** `Shift J` extends the marked run from the head's side - twice means twice counted. */
  @Test
  fun notebookKey_shiftJ_extendsTheRunByKey() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, markdownCell, secondCodeCell)))

    viewModel.notebookKey(NotebookChordIntent.ExtendMarked(SelectionReach.BELOW), FocusedCellInput())
    viewModel.notebookKey(NotebookChordIntent.ExtendMarked(SelectionReach.BELOW), FocusedCellInput())

    val state = viewModel.uiState.value
    assertEquals(listOf("c1", "c2", "c3"), state.selectedCellIds)
    assertEquals(2, state.headMovesByKey)
  }

  /**
   * `Ctrl A` moves the head to the last cell - the one endpoint a contiguous anchor+head model can
   * put "all" on - which is usually a cell the list has not composed. Counting it as a key move is
   * what `extendMarkedByKey` does for the same reason: the scroll-and-refocus effect is the only
   * thing that brings that frame on screen and hands it back the focus the next key needs.
   */
  @Test
  fun notebookKey_ctrlA_marksEveryCellAndCountsTheKeyMove() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, markdownCell, secondCodeCell)))

    viewModel.notebookKey(NotebookChordIntent.SelectAllCells, FocusedCellInput())

    val state = viewModel.uiState.value
    assertEquals(listOf("c1", "c2", "c3"), state.selectedCellIds)
    assertEquals(1, state.headMovesByKey)
  }

  /** `ArrowLeft` on a markdown heading folds it - and the persisted flag is what the save writes. */
  @Test
  fun notebookKey_arrowLeft_onAHeading_collapsesIt() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(markdownCell, codeCell)))

    viewModel.notebookKey(NotebookChordIntent.SelectHeadingAboveOrCollapse, FocusedCellInput())

    val state = viewModel.uiState.value
    assertTrue(state.cells.first { it.id == "c2" }.headingCollapsed)
    assertEquals(setOf("c1"), state.hiddenCellIds)
    assertTrue(state.dirty)
  }
}
