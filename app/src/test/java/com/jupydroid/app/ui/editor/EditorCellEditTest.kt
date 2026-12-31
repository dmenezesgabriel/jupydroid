@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Typing in a cell: the source the editor holds becomes the document's, it is marked dirty, and
 * it is written once after typing stops rather than per keystroke.
 */
class EditorCellEditTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun editCell_updatesTheSourceAndMarksTheNotebookDirty() = runTest {
    val viewModel = loadedEditor()

    viewModel.editCell("c1", "print(2)")

    assertEquals("print(2)", viewModel.uiState.value.cells.single().source)
    assertTrue(viewModel.uiState.value.dirty)
  }

  /**
   * A save per keystroke would write the file on every character. Debounced, so typing costs
   * one write - and the debounce is what the dirty flag exists to make visible.
   */
  @Test
  fun editCell_savesOnceAfterTypingStops() = runTest {
    val repository = RecordingNotebookRepository()
    val viewModel = loadedEditor(EditorSetup(repository = repository))
    // loadedEditor seeds the notebook through this same repository, so count from here.
    val writesBefore = repository.saveCount

    viewModel.editCell("c1", "p")
    viewModel.editCell("c1", "pr")
    viewModel.editCell("c1", "pri")
    advanceUntilIdle()

    assertEquals(1, repository.saveCount - writesBefore)
    assertEquals("pri", repository.readNotebook("nb-1").cells.single().source)
    assertTrue("a saved notebook is not dirty", !viewModel.uiState.value.dirty)
  }

  // The edit-must-reach-disk-before-the-debounce case moved to EditorTeardownTest with
  // saveNow(): leaving the screen is what triggers it, and onCleared is where that now lives.
}
