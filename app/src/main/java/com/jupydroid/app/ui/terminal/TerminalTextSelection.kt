package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import com.jupydroid.app.terminal.GridCursor
import com.jupydroid.app.terminal.GridTextSpan
import com.jupydroid.app.terminal.TerminalGrid
import com.jupydroid.app.terminal.wordColumnsAt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * A span of the terminal's text, from ([startColumn], [startRow]) to ([endColumn], [endRow]), both
 * ends inclusive, in the grid's external rows (negative is scrollback) - the four `mSel*` fields of
 * `TextSelectionCursorController` (termux-app `3df69d1d`).
 *
 * ```
 * TerminalTextSelection(startColumn = 3, startRow = 1, endColumn = 5, endRow = 1).covers(4, 1)   // true
 * ```
 */
data class TerminalTextSelection(val startColumn: Int, val startRow: Int, val endColumn: Int, val endRow: Int) {
  /** Whether the cell at ([column], [row]) is drawn as selected - `TerminalRenderer.render`'s `insideSelection`. */
  fun covers(column: Int, row: Int): Boolean {
    if (row < startRow || row > endRow) return false
    // Not before the start on its first row, and not past the end on its last one.
    return (row != startRow || column >= startColumn) && (row != endRow || column <= endColumn)
  }

  fun textIn(grid: TerminalGrid): String = grid.selectedText(
    GridTextSpan(
      start = GridCursor(row = startRow, column = startColumn),
      end = GridCursor(row = endRow, column = endColumn),
    ),
  )

  /**
   * The span with [end] moved to [cell], pinned to the other end rather than swapped past it -
   * `TextSelectionCursorController.updatePosition` (termux-app `3df69d1d`): a row past the other
   * end's is that row, and on one row a column past the other end's is that column.
   */
  fun withEndAt(end: TerminalSelectionEnd, cell: TerminalCellPosition): TerminalTextSelection = when (end) {
    TerminalSelectionEnd.START -> {
      val row = minOf(cell.row, endRow)
      copy(startColumn = minOf(cell.column, endColumn).takeIf { row == endRow } ?: cell.column, startRow = row)
    }
    TerminalSelectionEnd.END -> {
      val row = maxOf(cell.row, startRow)
      copy(endColumn = maxOf(cell.column, startColumn).takeIf { row == startRow } ?: cell.column, endRow = row)
    }
  }

  /** The same span, [rows] higher, for text that output has moved up. */
  fun movedUp(rows: Int): TerminalTextSelection = copy(startRow = startRow - rows, endRow = endRow - rows)

  /**
   * The pixels this span covers, from the top-left of column `0` of a view whose top row is
   * [topRow]: what the platform's floating toolbar is placed against, as
   * `TextSelectionCursorController.onGetContentRect` (termux-app `3df69d1d`) does. A span over
   * several rows covers them across all [columns].
   */
  fun boundsIn(cell: Size, columns: Int, topRow: Int): Rect {
    val oneRow = startRow == endRow
    val left = startColumn.takeIf { oneRow } ?: 0
    val right = (endColumn + 1).takeIf { oneRow } ?: columns
    return Rect(
      left = left * cell.width,
      top = (startRow - topRow) * cell.height,
      right = right * cell.width,
      bottom = (endRow - topRow + 1) * cell.height,
    )
  }
}

/**
 * The terminal's one selection: made by a long press, read by Copy, and moved along with the text
 * as output scrolls it. Its own class because `TerminalPaneViewModel` is at detekt's
 * `TooManyFunctions` cap.
 *
 * [grid] is read on every call rather than held, since the live grid is the alternate one while a
 * full-screen program runs.
 *
 * ```
 * val selector = TerminalTextSelector { emulator.screen.grid }
 * selector.selectWordAt(column = 4, row = 1)
 * selector.selectedText()   // "-la" over "ls -la x"
 * ```
 */
class TerminalTextSelector(private val grid: () -> TerminalGrid) {
  private val _selection = MutableStateFlow<TerminalTextSelection?>(null)
  val selection: StateFlow<TerminalTextSelection?> = _selection.asStateFlow()

  /** What a long press selects first: the word under it ([wordColumnsAt]). */
  fun selectWordAt(column: Int, row: Int) {
    val word = grid().wordColumnsAt(column, row)
    _selection.value = TerminalTextSelection(word.first, row, word.last, row)
  }

  /** A handle dragged [end] to [cell]; nothing happens with nothing selected. */
  fun moveEnd(end: TerminalSelectionEnd, cell: TerminalCellPosition) {
    _selection.value = _selection.value?.withEndAt(end, cell)
  }

  fun clear() {
    _selection.value = null
  }

  /** The selected text, or `null` when nothing is selected. */
  fun selectedText(): String? = _selection.value?.textIn(grid())

  /** Copy: the selected text goes to [copyToClipboard] and the selection ends - the reference's `ACTION_COPY`. */
  fun copyInto(copyToClipboard: (String) -> Unit) {
    selectedText()?.let(copyToClipboard)
    clear()
  }

  /**
   * Where the view's top row goes after output moved the content up [rowShift] rows.
   * `TerminalView.onScreenUpdated` (termux-app `3df69d1d`): with nothing selected the view returns
   * to the live screen (`0`); with a selection the view and the selection both move up with the
   * text, unless that would reach past the oldest row kept, where the selection is given up.
   */
  fun topRowAfterOutput(topRow: Int, rowShift: Int): Int {
    val selection = _selection.value
    val held = selection != null && -topRow + rowShift <= grid().activeTranscriptRows
    _selection.value = selection?.takeIf { held }?.movedUp(rowShift)
    return (topRow - rowShift).takeIf { held } ?: 0
  }
}
