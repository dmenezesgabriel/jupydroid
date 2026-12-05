package com.jupydroid.app.ui.editor

import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints

/**
 * How a table's grid is measured and placed: every column as wide as its widest cell, every row as
 * tall as its tallest. Incoming constraints are ignored on purpose - the caller wraps the table in
 * a horizontal scroll, so the width to fit is the content's own.
 *
 * Split from [RichTable]'s drawing on the file's function-count cap, and it is the seam the two
 * sides already had: the drawing composes cells, this measures them.
 */
internal fun MeasureScope.measureGrid(measurables: List<Measurable>, columnCount: Int): MeasureResult {
  val grid = measurables.chunked(columnCount)
  val columnWidths = grid.columnWidths(columnCount)
  val rowHeights = grid.rowHeights(columnWidths)
  val placeables = grid.mapIndexed { row, cells ->
    cells.mapIndexed { column, cell ->
      cell.measure(Constraints.fixed(columnWidths[column], rowHeights[row]))
    }
  }
  return layout(columnWidths.sum(), rowHeights.sum()) { placeGrid(placeables, rowHeights) }
}

private fun List<List<Measurable>>.columnWidths(columnCount: Int): IntArray = IntArray(columnCount) { column ->
  maxOf { row ->
    val cell = row[column]
    cell.maxIntrinsicWidth(Int.MAX_VALUE)
  }
}

private fun List<List<Measurable>>.rowHeights(columnWidths: IntArray): List<Int> = map { row ->
  val heights = row.mapIndexed { column, cell -> cell.maxIntrinsicHeight(columnWidths[column]) }
  heights.max()
}

private fun Placeable.PlacementScope.placeGrid(grid: List<List<Placeable>>, rowHeights: List<Int>) {
  var y = 0
  grid.forEachIndexed { row, cells ->
    var x = 0
    cells.forEach { cell ->
      cell.placeRelative(x, y)
      x += cell.width
    }
    y += rowHeights[row]
  }
}
