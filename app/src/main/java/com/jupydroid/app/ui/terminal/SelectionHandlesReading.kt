package com.jupydroid.app.ui.terminal

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize

/**
 * What [TerminalSelectionHandles] draws its two handles from: the selection, the cell and grid it lies
 * over, the row scrolled to, and where column 0 of that view sits in the parent. Its acts stay
 * parameters of the composable, because a reading holds values only (ADR-0245).
 *
 * ```
 * SelectionHandlesReading(span, cellPx, IntSize(screen.columns, screen.rows), state.topRow, origin)
 * ```
 */
@Immutable
data class SelectionHandlesReading(
  val selection: TerminalTextSelection,
  val cell: Size,
  val grid: IntSize,
  val topRow: Int,
  val origin: Offset,
)
