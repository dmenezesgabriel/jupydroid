package com.jupydroid.app.terminal

/**
 * A rectangle of cells on a [TerminalGrid]: [left] and [top] name its first column and row,
 * [width] and [height] how many cells it spans.
 *
 * ```
 * grid.blockSet(GridRectangle(left = 0, top = 0, width = 80, height = 24), ' '.code, CellStyle.NORMAL)
 * ```
 */
data class GridRectangle(val left: Int, val top: Int, val width: Int, val height: Int)
