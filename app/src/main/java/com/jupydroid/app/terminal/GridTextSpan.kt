package com.jupydroid.app.terminal

/**
 * An inclusive span of cells read back from a [TerminalGrid], from [start] to [end], with the
 * line-join choices [TerminalGrid.selectedText] applies.
 *
 * ```
 * grid.selectedText(GridTextSpan(GridCursor(row = 0, column = 0), GridCursor(row = 1, column = 1)))
 * ```
 */
data class GridTextSpan(
  val start: GridCursor,
  val end: GridCursor,
  val joinBackLines: Boolean = true,
  val joinFullLines: Boolean = false,
)
