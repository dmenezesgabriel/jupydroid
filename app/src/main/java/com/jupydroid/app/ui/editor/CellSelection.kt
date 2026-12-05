package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellKind

/**
 * Selecting a cell and moving between the two [CellMode]s, as pure functions.
 *
 * Beside [CellEdits] and for the same reason: what the notebook becomes after a gesture is
 * decided by something a test can call directly, with no composition or coroutine in the way.
 */

/**
 * Makes [cellId] the one cell every cell-scoped action means - JupyterLab's `activeCellIndex`,
 * by id rather than by position because our cells are keyed and reorderable.
 *
 * Selecting is **not** editing: the mode is left where it was. That is JupyterLab's split too -
 * `_evtFocusIn` sets `activeCellIndex` whenever focus lands anywhere in a cell, and only asks for
 * edit mode when the focused node is inside the *editor*
 * (`packages/notebook/src/widget.ts:3547-3562`).
 *
 * A cell that is not there is not selected. The alternative - a selection naming a missing cell -
 * makes every later action silently do nothing.
 */
fun EditorUiState.withCellSelected(cellId: String): EditorUiState {
  if (cells.none { it.id == cellId }) return this
  return copy(selectedCellId = cellId)
}

/**
 * Moves the head onto [cellId], dropping the marked run first when that cell is outside it - the
 * menu-on-a-cell rule (`packages/notebook/src/widget.ts:3160-3167`), shared by every ask whose
 * answer lands on one cell.
 */
internal fun EditorUiState.withHeadOn(cellId: String): EditorUiState {
  if (cellId in selectedCellIds) return this
  return withSelectionCollapsed().withCellSelected(cellId)
}

/**
 * Moves between command and edit mode, with the two side effects JupyterLab's `setMode` has.
 *
 * **Edit mode needs a cell.** `if (!activeCell) newValue = 'command'` is the first thing
 * `setMode` does, so asking to edit with nothing selected is not an error - it just does not
 * happen.
 *
 * **Editing expands a collapsed cell** (`activeCell!.inputHidden = false`). Reachable here
 * because a cell can be collapsed from the menu and then asked to edit from the keyboard, and
 * without it the caret would land in something that is not on screen.
 *
 * **Editing also drops a selected run** - *"Edit mode deselects all cells"*, `setMode` at
 * `packages/notebook/src/widget.ts:1925-1929`. One line there, and here it is what lets a tap into
 * a cell keep meaning "type in this one" while a run is marked, instead of needing a gesture that
 * says "leave selection mode first".
 */
fun EditorUiState.withMode(next: CellMode): EditorUiState {
  val editing = selectedCellId?.takeIf { next == CellMode.EDIT }
    ?: return copy(mode = CellMode.COMMAND)
  return copy(
    mode = CellMode.EDIT,
    anchorCellId = null,
    cells = cells.map { cell ->
      if (cell.id != editing) return@map cell
      cell.copy(sourceHidden = false)
    },
  )
}

/**
 * What `notebook:enter-edit-mode` asks of the state (`tracker.json:443-448`).
 *
 * Upstream sets `widget.mode = 'edit'` and focuses the editor; here the ask is the caret, and the
 * mode arrives with the focus event the field reports - asking for edit mode directly would mean
 * claiming a focus that has not landed yet. A code or raw cell asks through [EditorUiState.cellTakingCaret];
 * a markdown cell opens its editor, whose own ask is what [EditorUiState.markdownTakingCaret] is for.
 *
 * `activeCell!.inputHidden = false` again: entering edit on a collapsed cell expands the source
 * the caret lands in, so the transform unhides before it asks.
 */
fun EditorUiState.withEditRequested(): EditorUiState {
  val head = cells.firstOrNull { it.id == selectedCellId } ?: return this
  val shown = copy(
    cells = cells.map { cell ->
      if (cell.id != head.id) return@map cell
      cell.copy(sourceHidden = false)
    },
  )
  return when (head.kind) {
    CellKind.MARKDOWN -> shown.withMarkdownEditorOpened(head.id)
    CellKind.CODE, CellKind.RAW -> shown.copy(cellTakingCaret = head.id)
  }
}

/**
 * Focus landing on a cell's frame, as a state transform - upstream's `_evtFocusIn` on `.jp-Cell`
 * (`packages/notebook/src/widget.ts:3541-3563`): select the cell first, then the mode, and a cell
 * node holding focus is never the editor, so the mode is command. The order matters on a cell
 * that was being edited: upstream's own sequence leaves edit before it changes the active cell.
 */
fun EditorUiState.withCellActivated(cellId: String): EditorUiState {
  if (cells.none { it.id == cellId }) return this
  return withCellSelected(cellId).withMode(CellMode.COMMAND)
}

/**
 * A cell's editor took or lost focus - the only report that moves this notebook between its two
 * modes, and JupyterLab's `_evtFocusIn`/`_evtFocusOut` under different names
 * (`packages/notebook/src/widget.ts:3541-3599`). It follows both closely.
 *
 * **Gained: select, then edit — in that order, and it is load-bearing.** JupyterLab sets
 * `activeCellIndex` before calling `setMode` and says why in as many words: *"Cell index needs
 * to be updated before changing mode, otherwise the previous cell may get un-rendered"*. Editing
 * is done *to* the selected cell, so selecting second would apply it to whichever cell was
 * selected before.
 *
 * **Lost: only if [cellId] is still the selected cell.** If focus went straight to another cell,
 * that cell has already selected itself and this is a stale report from the one it left. The
 * guard is JupyterLab's `relatedTarget` check under a different name - both are asking "did focus
 * go somewhere that still counts as editing?" - and without it a cell scrolling out of a
 * `LazyColumn` and being disposed would drop the notebook out of edit mode while the user is
 * typing in a different one.
 */
internal fun EditorUiState.withFocusReported(cellId: String, focused: Boolean): EditorUiState = when (focused) {
  true -> withCellSelected(cellId).withMode(CellMode.EDIT)
  false -> when (selectedCellId == cellId) {
    true -> withMode(CellMode.COMMAND)
    false -> this
  }
}

/**
 * `notebook:move-cursor-{up,down}` - the head stepping one *visible* cell, `ArrowUp`/`K` and
 * `ArrowDown`/`J` in command mode.
 *
 * `selectAbove`/`selectBelow` walk the widgets skipping `isHidden` and `inputHidden` ones
 * (`packages/notebook/src/actions.tsx:1128-1132`), which is why the scan reads [hiddenCellIds]
 * and [Cell.sourceHidden] rather than stepping ±1. A collapsed cell is never a stop on the way.
 *
 * Two rules come straight out of them, and the first is the one a first guess gets wrong:
 *
 * - **The edges bail before anything changes** - `selectAbove` returns on index 0 and
 *   `selectBelow` on the last non-hidden cell (`:1110-1115`, `:1150-1155`), *before*
 *   `deselectAll` is reached. A move that goes nowhere keeps the marked run. (`selectBelow`
 *   there also focuses the notebook's footer, which ours does not draw as a focus target - the
 *   head simply stays.)
 * - **A real move deselects** - `activeCellIndex = …` then `deselectAll()` (`:1136-1140`,
 *   `:1168-1173`). The mode is left alone, which is what lets a move out of a marked run stay a
 *   command-mode act.
 *
 * Each move counts on [EditorUiState.headMovesByKey], the event the screen's scroll-and-refocus
 * effect listens for; a step that goes nowhere counts nothing.
 */
fun EditorUiState.withCursorMoved(direction: CursorDirection): EditorUiState {
  val at = cells.indexOfFirst { it.id == selectedCellId }
  if (at < 0) return this
  val target = nextVisibleAt(at, direction)
  return target?.let {
    copy(
      selectedCellId = cells[it].id,
      anchorCellId = null,
      headMovesByKey = headMovesByKey + 1,
    )
  } ?: this
}

/** The index [direction]'s key lands on: one cell over, skipping `sourceHidden` and folded cells. */
private fun EditorUiState.nextVisibleAt(at: Int, direction: CursorDirection): Int? {
  val hidden = hiddenCellIds
  val step = when (direction) {
    CursorDirection.UP -> -1
    CursorDirection.DOWN -> 1
  }
  return generateSequence(at + step) { it + step }
    .takeWhile { it in cells.indices }
    .firstOrNull { !cells[it].sourceHidden && cells[it].id !in hidden }
}

/**
 * Drops a selection whose cell is gone, and falls back to command mode when it does.
 *
 * The id-based equivalent of JupyterLab clamping `activeCellIndex` to the bounds of the cell
 * list. Applied after any transform that can remove a cell; a selection pointing at nothing is
 * worse than none, because it looks live and every action scoped to it quietly no-ops.
 *
 * **Both ends are clamped**, and the anchor for the same reason as the head: a run whose anchor
 * has been deleted is a range that cannot be computed, so `selectedCellIds` would silently narrow
 * to one cell while the bar above it still said three.
 */
fun EditorUiState.withSelectionClamped(): EditorUiState {
  val anchored = anchorCellId?.takeIf { anchor -> cells.any { it.id == anchor } }
  val alive = selectedCellId != null && cells.any { it.id == selectedCellId }
  if (!alive) return copy(selectedCellId = null, anchorCellId = null, mode = CellMode.COMMAND)
  return withAnchorClampedTo(anchored)
}

private fun EditorUiState.withAnchorClampedTo(anchored: String?): EditorUiState {
  if (anchored == anchorCellId) return this
  return copy(anchorCellId = anchored)
}

/**
 * `handleState`'s index clamp (`actions.tsx:310`): a head whose cell is gone keeps its *index*
 * and takes the cell that slid into it, clamped to the list's end - `deselectAll` drops marks,
 * never the head, so a notebook with cells always has one the keys can act on. [at] is the
 * index the head sat at *before* the change that removed it; callers pass the pre-change list's
 * answer.
 */
internal fun EditorUiState.withHeadOnIndex(at: Int): EditorUiState {
  val headless = selectedCellId == null || cells.none { it.id == selectedCellId }
  if (!headless || at < 0) return this
  return cells.getOrNull(minOf(at, cells.lastIndex))?.let { withCellSelected(it.id) } ?: this
}
