@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import androidx.compose.ui.text.TextRange
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.domain.model.CellKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The structural edits one entry point offers: insert, move, duplicate and delete; a split that
 * cuts the field's text in two; and the undo and redo a person presses afterwards.
 */
class EditorCellOperationsTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun applyTo_insertsMovesDuplicatesAndDeletesThroughOneEntryPoint() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell)))

    viewModel.edits.applyTo("c1", CellAction.Insert(CellKind.MARKDOWN))
    assertEquals(3, viewModel.uiState.value.cells.size)
    assertEquals(CellKind.MARKDOWN, viewModel.uiState.value.cells[1].kind)

    viewModel.edits.applyTo("c1", CellAction.Move(CellMove.DOWN))
    assertEquals(1, viewModel.uiState.value.cells.indexOfFirst { it.id == "c1" })

    viewModel.edits.applyTo("c1", CellAction.Duplicate)
    assertEquals(4, viewModel.uiState.value.cells.size)

    viewModel.edits.applyTo("c1", CellAction.Delete)
    assertTrue(viewModel.uiState.value.cells.none { it.id == "c1" })
  }

  /** Every inserted or duplicated cell needs an id of its own, or the list keys collide. */
  @Test
  fun applyTo_givesEveryNewCellAnIdNobodyElseHas() = runTest {
    val viewModel = loadedEditor()

    repeat(3) { viewModel.edits.applyTo("c1", CellAction.Duplicate) }

    val ids = viewModel.uiState.value.cells.map { it.id }
    assertEquals("ids must be unique, got $ids", ids.size, ids.toSet().size)
  }

  /** Re-ordering a notebook must survive leaving the screen exactly as typing does. */
  @Test
  fun applyTo_savesTheNewOrderOnTheSameDebounceAsAnEdit() = runTest {
    val repository = FakeNotebookRepository()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell), repository = repository))

    viewModel.edits.applyTo("c3", CellAction.Move(CellMove.UP))
    advanceUntilIdle()

    assertEquals(listOf("c3", "c1"), repository.readNotebook("nb-1").cells.map { it.id })
  }

  @Test
  fun applyTo_clearOutputsRemovesWhatTheCellHadProduced() = runTest {
    val viewModel = loadedEditor()
    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.outputs["c1"].orEmpty().isNotEmpty())

    viewModel.edits.applyTo("c1", CellAction.ClearOutputs)

    assertTrue(viewModel.uiState.value.outputs["c1"].isNullOrEmpty())
    assertEquals(null, viewModel.uiState.value.executionCounts["c1"])
  }

  // --- Splitting a cell ---

  /**
   * A split is an edit to the document like any other, so it reaches disk on the same debounce -
   * and it reaches it holding the **editor's** text, which is what a caret that beat the 150ms
   * report would otherwise have split against a stale copy.
   */
  @Test
  fun split_cutsTheEditorsTextInTwoAndSavesBoth() = runTest {
    val repository = FakeNotebookRepository()
    val viewModel = loadedEditor(EditorSetup(repository = repository))

    viewModel.edits.applyTo("c1", CellAction.Split, CellEditorText("print(1)\nprint(2)", TextRange(9)))
    advanceUntilIdle()

    val saved = repository.readNotebook("nb-1").cells
    assertEquals(listOf("print(1)", "print(2)"), saved.map { it.source })
    // The original cell is the last fragment, so its id is the one that stayed.
    assertEquals("c1", saved.last().id)
  }

  // --- Taking a cell operation back ---

  /** Undoing is an edit to the document, so it is written on the debounce every other one uses. */
  @Test
  fun undo_putsTheCellBackAndSavesOnTheSameDebounce() = runTest {
    val repository = FakeNotebookRepository()
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell), repository = repository))

    viewModel.edits.applyTo("c3", CellAction.Delete)
    viewModel.edits.undo()
    advanceUntilIdle()

    assertEquals(listOf("c1", "c3"), viewModel.uiState.value.cells.map { it.id })
    assertEquals(listOf("c1", "c3"), repository.readNotebook("nb-1").cells.map { it.id })
  }

  @Test
  fun redo_replaysWhatTheUndoTookBack() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell)))

    viewModel.edits.applyTo("c3", CellAction.Delete)
    viewModel.edits.undo()
    viewModel.edits.redo()
    advanceUntilIdle()

    assertEquals(listOf("c1"), viewModel.uiState.value.cells.map { it.id })
  }

  /** Nothing is offered to press until there is something to take back - the button reads this. */
  @Test
  fun uiState_offersNothingToUndoUntilACellOperationHappens() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell)))
    assertTrue(viewModel.uiState.value.undoable.isEmpty())
    assertTrue(viewModel.uiState.value.redoable.isEmpty())

    viewModel.edits.applyTo("c1", CellAction.Duplicate)

    assertEquals(1, viewModel.uiState.value.undoable.size)
    assertTrue(viewModel.uiState.value.redoable.isEmpty())
  }
}
