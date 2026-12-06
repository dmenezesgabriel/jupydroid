package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.theme.JupydroidTheme
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What the notebook's cell list composes, measured on the instrumented surface a person's frame
 * reaches: the semantics tree holds only composed nodes, so a cell with no node was never built.
 *
 * GAP-221 (`docs/architecture.md` §11) said "the whole document is composed"; it is not.
 * `EditorContent` is a `LazyColumn` keyed by cell id, and 30 cells of `pass` hold 6 frames on
 * `SM-X216B`. The one cell that outlives its viewport is the focused head: `Modifier.focusable`
 * pins a focused item through `PinnableContainer` so the list does not dispose the owner of the
 * keyboard's focus, and the head frame owns that focus until the head moves.
 */
@RunWith(AndroidJUnit4::class)
class EditorCellsWindowTest : NotebookKeyFixture() {

  /** The window is smaller than the document, and the cells past its fold hold nothing. */
  @Test
  fun aCellPastTheViewportIsNotComposed() {
    showNotebook(THIRTY_CELLS)

    val composed = composedCellIds()
    assertTrue(
      "the list composed ${composed.size} of ${THIRTY_CELLS.size} cells - a window is not in play",
      composed.size < THIRTY_CELLS.size,
    )
    cellFrame("c1").assertExists()
    cellFrame("c30").assertDoesNotExist()
  }

  /** Reaching a far cell composes it, and a cell between it and the viewport holds nothing. */
  @Test
  fun aCellThatLeavesTheViewportIsDisposed() {
    showNotebook(THIRTY_CELLS)
    scrollToLastCell()

    cellFrame("c30").assertExists()
    cellFrame("c2").assertDoesNotExist()
  }

  /** The focused head is the one cell that stays composed off screen, and moving it releases it. */
  @Test
  fun theFocusedHeadOutlivesItsViewportUntilTheHeadMoves() {
    showNotebook(THIRTY_CELLS)
    scrollToLastCell()
    cellFrame("c1").assertExists()

    moveHeadTo("c30")
    compose.waitForIdle()

    cellFrame("c30").assertExists()
    cellFrame("c1").assertDoesNotExist()
  }

  private fun showNotebook(cells: List<Cell>) {
    val settingsRepository = FakeEditorSettingsRepository(EditorSettings())
    viewModel = notebookViewModel(settingsRepository, *cells.toTypedArray())
    compose.setContent { NotebookScreen(settingsRepository) }
    compose.waitUntil(TIMEOUT_MILLIS) { allCellsShown(cells) }
  }

  @Composable
  private fun NotebookScreen(settingsRepository: FakeEditorSettingsRepository) {
    JupydroidTheme { editorScreen(viewModel, settingsRepository, onSaveAs = {}) }
  }

  private fun allCellsShown(cells: List<Cell>): Boolean {
    val shown = editorState().cells
    return shown.size == cells.size
  }

  private fun scrollToLastCell() {
    val list = compose.onNode(hasScrollToIndexAction())
    list.performScrollToIndex(THIRTY_CELLS.lastIndex)
  }

  private fun moveHeadTo(cellId: String) {
    compose.runOnIdle { selectCell(cellId) }
    compose.waitUntil(TIMEOUT_MILLIS) { headIs(cellId) }
  }

  private fun selectCell(cellId: String) {
    val selection = viewModel.selection
    selection.activate(cellId)
  }

  private fun headIs(cellId: String): Boolean {
    val state = editorState()
    return state.selectedCellId == cellId
  }

  private fun editorState(): EditorUiState {
    val flow = viewModel.uiState
    return flow.value
  }

  /** The cell frames the composition holds - a frame reaches the semantics tree only when composed. */
  private fun composedCellIds(): List<String> {
    val frames = composedFrames()
    return frames.map { node -> frameId(node) }
  }

  private fun composedFrames(): List<SemanticsNode> {
    val matcher = SemanticsMatcher.keyIsDefined(CellFrameIdKey)
    val found = compose.onAllNodes(matcher, useUnmergedTree = true)
    return found.fetchSemanticsNodes()
  }

  private fun frameId(node: SemanticsNode): String {
    val config = node.config
    return config[CellFrameIdKey]
  }

  private companion object {
    val THIRTY_CELLS = (1..30).map { number -> Cell("c$number", CellKind.CODE, "pass") }
  }
}
