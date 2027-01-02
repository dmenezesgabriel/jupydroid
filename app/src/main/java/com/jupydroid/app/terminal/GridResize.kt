package com.jupydroid.app.terminal

/**
 * One request to [TerminalGrid.resize]: the target [columns] and [screenRows], the ring's
 * [totalRows] capacity, the [cursor] before reflow, and the [style] newly exposed cells are
 * blanked with.
 *
 * ```
 * grid.resize(GridResize(80, 24, 2000, GridCursor(row = 0, column = 0), CellStyle.NORMAL))
 * ```
 */
data class GridResize(
  val columns: Int,
  val screenRows: Int,
  val totalRows: Int,
  val cursor: GridCursor,
  val style: CellStyle,
)
