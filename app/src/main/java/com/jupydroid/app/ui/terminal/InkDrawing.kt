package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * A run the terminal inks itself: each code point's shapes from [CellGlyphs] filled into the cells it
 * occupies, one rectangle per span of like shapes.
 *
 * **The span, not the glyph, is what is drawn.** A cell's edge falls on a fractional pixel column -
 * 18 x 14.81 px is 266.64 - so two rectangles that abut there cover part of the column each, and
 * between them repaint the same dim line this rule exists to remove. One rectangle over a span of
 * like shapes has no interior edge at all, and a span of one glyph - every box-drawing stroke - is
 * drawn exactly as before (ADR-0228).
 *
 * ```
 * with(renderer) { drawInkRun(chars, run, rowTop, Color(foreColor)) }
 * ```
 */
internal fun DrawScope.drawInkRun(chars: CharArray, run: Run, rowTop: Float, ink: Color, renderer: GlyphRenderer) {
  val cell = renderer.cell
  var column = run.startColumn
  var index = run.startIndex
  while (index < run.endIndex) {
    val first = glyphAt(chars, index, chars.size)
    val inks = CellGlyphs.inkOf(first.codePoint)
    val shapes = inks.orEmpty()
    val span = inkSpan(chars, index, run.endIndex, shapes)
    drawShapes(shapes, Offset(column * cell.width, rowTop), Size(span.cells * cell.width, cell.height), ink)
    column += span.cells
    index = span.endIndex
  }
}

/** How many cells from [index] draw [shapes], and the index the run continues at - at least one glyph. */
private fun inkSpan(chars: CharArray, index: Int, runEnd: Int, shapes: List<GlyphInk>): InkSpan {
  var cells = 0
  var end = index
  while (end < runEnd) {
    val glyph = glyphAt(chars, end, chars.size)
    if (CellGlyphs.inkOf(glyph.codePoint) != shapes) break
    cells += glyph.cells
    end = glyph.endIndex
  }
  return InkSpan(cells, end)
}

/** The cells one rectangle is filled over, and the index the run continues at. */
private class InkSpan(val cells: Int, val endIndex: Int)

/**
 * [shapes] from [CellGlyphs], in [ink], inside [size] at [topLeft] - a full block is that rectangle
 * exactly, which is what closes the seam between two stacked rows.
 */
internal fun DrawScope.drawShapes(shapes: List<GlyphInk>, topLeft: Offset, size: Size, ink: Color) {
  for (shape in shapes) {
    val filled = shape as GlyphInk.Filled
    drawRect(
      color = ink.copy(alpha = ink.alpha * filled.alpha),
      topLeft = Offset(topLeft.x + filled.left * size.width, topLeft.y + filled.top * size.height),
      size = Size((filled.right - filled.left) * size.width, (filled.bottom - filled.top) * size.height),
    )
  }
}
