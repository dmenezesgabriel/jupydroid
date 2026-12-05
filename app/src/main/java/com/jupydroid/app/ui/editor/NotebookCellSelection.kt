package com.jupydroid.app.ui.editor

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the notebook marks: the six commands [SelectionTopBar] drives.
 *
 * Beside [NotebookCellEdits] and split from it on the same seam the reference draws. A selection
 * is not the document - `NotebookRevision` does not carry one, `NotebookActions.undo` ends with a
 * `deselectAll()` rather than restoring what was marked - so **nothing here schedules a save**.
 * That is the whole reason it is not a method on the edits: every one of those writes, and none of
 * these has anything to write.
 *
 * ```
 * val selection = NotebookCellSelection(uiState)
 * selection.extendTo("c3")   // the run now runs from the anchor to c3
 * ```
 */
class NotebookCellSelection(private val uiState: MutableStateFlow<EditorUiState>) {
  /** Moves the head - the touch analogue of a shift-click, and what a cell's tick does. */
  fun extendTo(cellId: String) = uiState.update { it.withSelectionExtendedTo(cellId) }

  /** The four `notebook:extend-marked-cells-*` commands. */
  fun extend(reach: SelectionReach) = uiState.update { it.withSelectionExtended(reach) }

  /**
   * The same four commands reached by a hardware chord - `Shift`+arrows/`J`/`K`/`Home`/`End`.
   * Unlike a touch extend, a key moves the *head's focus owner* with it, which is what
   * [EditorUiState.headMovesByKey] counts and the screen's scroll-and-refocus effect answers.
   */
  fun extendMarkedByKey(reach: SelectionReach) = uiState.update { before ->
    val after = before.withSelectionExtended(reach)
    if (after == before) return@update before
    after.copy(headMovesByKey = after.headMovesByKey + 1)
  }

  /** `notebook:move-cursor-{up,down}` - `ArrowUp`/`K`, `ArrowDown`/`J`. */
  fun moveCursor(direction: CursorDirection) = uiState.update { it.withCursorMoved(direction) }

  /** `notebook:select-all`. */
  fun selectAll() = uiState.update { it.withAllCellsSelected() }

  /**
   * The same command reached by `Ctrl`+`A`. The head lands on the last cell, which is usually one
   * the list has not composed, so [extendMarkedByKey]'s counting applies here too: without it the
   * frame's focus owner is gone and every later key lands nowhere.
   */
  fun selectAllByKey() = uiState.update {
    it.withAllCellsSelected().copy(headMovesByKey = it.headMovesByKey + 1)
  }

  /** `notebook:deselect-all`, which is also how the mode is left. */
  fun deselectAll() = uiState.update { it.withSelectionCollapsed() }

  /**
   * Focus landing on a cell's frame - upstream's `_evtFocusIn`. Also what a tap on the cell's
   * chrome asks for, since upstream's `_evtMouseDown` settles on the same selection.
   */
  fun activate(cellId: String) = uiState.update { it.withCellActivated(cellId) }

  /** `notebook:enter-edit-mode` - the ask is for the caret; the mode arrives with its focus. */
  fun enterEditMode() = uiState.update { it.withEditRequested() }
}
