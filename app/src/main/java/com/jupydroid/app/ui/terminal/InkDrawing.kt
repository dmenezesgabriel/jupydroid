package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * A run the terminal inks itself: each code point's shapes from [CellGlyphs] filled into the cells it
 * occupies, one rectangle per span of like shapes.
 *
 * **The span, not the glyph, is what is drawn.** A cell's edge falls on a fractional pixel column -
 * 18 x 14.81 px is 266.64 - so two rectangles that abut there cover part of the column each, and
 * between them repaint the same dim line this rule exists to remove. One rectangle over a span of
 * like shapes has no interior edge at all, and a span of one glyph - every box-drawing stroke - is
 * drawn exactly as before (ADR-0228). The merge holds only for shapes that span the cell's width:
 * two `▌` are two rectangles, because one over the span would paint the halves they leave blank.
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
    val glyph = glyphAt(chars, index, chars.size)
    val shapes = CellGlyphs.inkOf(glyph.codePoint)
    if (shapes == null) {
      drawBoxGlyph(glyph, Offset(column * cell.width, rowTop), cell, ink)
      column += glyph.cells
      index = glyph.endIndex
      continue
    }
    val span = inkSpan(chars, index, run.endIndex, shapes)
    drawShapes(shapes, Offset(column * cell.width, rowTop), Size(span.cells * cell.width, cell.height), ink)
    column += span.cells
    index = span.endIndex
  }
}

/** How many cells from [index] draw [shapes], and the index the run continues at - at least one glyph. */
private fun inkSpan(chars: CharArray, index: Int, runEnd: Int, shapes: List<GlyphInk>): InkSpan {
  val first = glyphAt(chars, index, chars.size)
  if (!repeatsAcrossCells(shapes)) return InkSpan(first.cells, first.endIndex)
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

/**
 * Whether one rectangle over a span of [shapes] is the same ink as one of them in each cell - the
 * condition [inkSpan] merges on, and [GlyphInk.Filled.repeatsAcrossCells]'s own statement of it.
 */
private fun repeatsAcrossCells(shapes: List<GlyphInk>): Boolean = shapes.all { shape ->
  (shape as GlyphInk.Filled).repeatsAcrossCells
}

/** The cells one rectangle is filled over, and the index the run continues at. */
private class InkSpan(val cells: Int, val endIndex: Int)

/**
 * One ink glyph in [size] at [topLeft]: its block shapes, or its box-drawing arms or corner.
 *
 * The cursor's inverted repaint takes this same entry point, so a `vi` cursor on a box corner shows
 * that corner reversed rather than a hole.
 */
internal fun DrawScope.drawInkGlyph(glyph: Glyph, topLeft: Offset, size: Size, ink: Color) {
  val shapes = CellGlyphs.inkOf(glyph.codePoint)
  if (shapes != null) {
    drawShapes(shapes, topLeft, size, ink)
    return
  }
  drawBoxGlyph(glyph, topLeft, size, ink)
}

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

/**
 * One box-drawing glyph in its own cell: its arms as strokes meeting at the cell's centre, or its
 * corner as a quarter arc. Every arm reaches the cell's own pixel edge, which is what makes two
 * neighbouring cells' lines one line (ADR-0229).
 */
private fun DrawScope.drawBoxGlyph(glyph: Glyph, topLeft: Offset, cell: Size, ink: Color) {
  val pixels = CellPixels(left = topLeft.x, top = topLeft.y, width = cell.width, height = cell.height)
  val arms = CellGlyphs.armsOf(glyph.codePoint)
  if (arms != null) {
    drawArms(pixels.rectsOf(arms), ink)
    return
  }
  val codePoint = glyph.codePoint
  val arc = requireNotNull(CellGlyphs.arcOf(codePoint)) {
    "U+${codePoint.toString(16)} is an ink glyph with neither shapes, arms nor an arc"
  }
  drawCorner(pixels.cornerOf(arc), pixels.light, ink)
}

/**
 * The arms as one path, so the junction they share is painted once: two rectangles that met there
 * from separate draws would each cover part of the same pixel and leave the dim line this rule
 * exists to remove.
 */
private fun DrawScope.drawArms(rects: List<Rect>, ink: Color) {
  val path = Path()
  for (rect in rects) path.addRect(rect)
  drawPath(path, ink)
}

/**
 * A rounded corner as one stroked path: the arm in from the cell's edge, the quarter circle, the arm
 * out to the other edge. A stroke, not two fills and an arc, so the joins inside it carry no seam.
 */
private fun DrawScope.drawCorner(corner: CornerArc, light: Int, ink: Color) {
  val from = corner.from
  val to = corner.to
  val path = Path()
  path.moveTo(from.x, from.y)
  path.arcTo(corner.circle, corner.startAngle, QUARTER_TURN, forceMoveTo = false)
  path.lineTo(to.x, to.y)
  drawPath(path, ink, style = Stroke(width = light.toFloat()))
}

/** A corner's two arms are a quarter turn apart, always clockwise from [CornerArc.startAngle]. */
private const val QUARTER_TURN = 90f
