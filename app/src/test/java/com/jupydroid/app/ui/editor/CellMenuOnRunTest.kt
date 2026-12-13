package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.EditorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The cell menu and the run: a menu on a cell inside the run acts on the whole run, and one on a
 * cell outside it acts on that cell alone.
 */
class CellMenuOnRunTest {
  /**
   * A menu opened on a cell outside the run means **that** cell: the reference sets
   * `activeCellIndex` for a press anywhere in a cell and deselects when the press is outside the
   * selection (`packages/notebook/src/widget.ts:3160-3167`). Reachable here only through a cell's
   * TalkBack context menu, because the `⋮` is hidden while a run is marked.
   */
  @Test
  fun aMenuOnACellOutsideTheRunActsOnThatCellAlone() = runTest {
    val state = MutableStateFlow(markedRun("a", "b"))
    val edits = NotebookCellEdits(
      state,
      DocumentAutosave(TestScope(testScheduler), MutableStateFlow(EditorSettings()), { false }) {},
    )

    edits.applyTo("c", CellAction.Delete)

    assertEquals(listOf("a", "b"), state.value.cells.map { it.id })
    assertFalse(state.value.selecting)
  }

  /**
   * **A stale id is a no-op, which the operand rule nearly broke.** `CellEdits` has promised since
   * 4b that a menu outliving the cell it was opened on does nothing, and the first version of
   * [EditorUiState.applyingFrom] collapsed the run *before* discovering the cell was gone - leaving
   * the old head selected and deleting **that** cell instead. Found by re-reading the diff rather
   * than by a failure, which is why the case is written down here.
   */
  @Test
  fun aMenuOnACellThatHasGoneDoesNothingAtAll() {
    val run = markedRun("a", "b")

    assertEquals(run, run.applyingFrom("gone", CellAction.Delete))
  }

  @Test
  fun aMenuOnACellInsideTheRunActsOnTheWholeRun() = runTest {
    val state = MutableStateFlow(markedRun("a", "b"))
    val edits = NotebookCellEdits(
      state,
      DocumentAutosave(TestScope(testScheduler), MutableStateFlow(EditorSettings()), { false }) {},
    )

    edits.applyTo("a", CellAction.Delete)

    assertEquals(listOf("c"), state.value.cells.map { it.id })
  }
}
