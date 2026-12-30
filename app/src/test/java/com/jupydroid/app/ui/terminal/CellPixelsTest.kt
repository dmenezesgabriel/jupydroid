package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * Where a box-drawing glyph's ink falls inside its cell, in pixels.
 *
 * The tablet's cell is 14.81 x 30.77 px, so this is the half a device frame cannot read cheaply:
 * that a light `─` and a light `│` are the same thickness (the reason the arm table is weights
 * rather than cell fractions), that a stroke is a whole number of pixels, and that two stacked
 * cells name the same boundary scanline so their strokes join there. What the pixels look like is
 * `TerminalBoxSeamsTest`'s, on the device.
 */
class CellPixelsTest {
  /** An eighth of the cell's width, rounded to the pixel grid: two pixels on this device, heavy four. */
  @Test
  fun aLightStrokeIsAnEighthOfTheCellWidth() {
    val pixels = tabletCell()
    assertEquals(2, pixels.light)
    assertEquals(4, pixels.heavy)
  }

  /**
   * A horizontal stroke is as thick as a vertical one. Fractions of the cell could not say this: in
   * a cell twice as tall as it is wide, an eighth of the height is twice an eighth of the width, and
   * a box's top border would come out heavier than its sides.
   */
  @Test
  fun aHorizontalStrokeIsAsThickAsAVerticalOne() {
    val pixels = tabletCell()
    val bar = rectsOf(LIGHT_HORIZONTAL, pixels).first()
    val stem = rectsOf(LIGHT_VERTICAL, pixels).first()
    assertEquals(stem.width, bar.height)
    assertEquals(2f, bar.height)
  }

  /** Every arm leaves the cell on the cell's own edge - what makes its neighbour's stroke continue it. */
  @Test
  fun anArmLeavesTheCellOnItsOwnEdge() {
    val pixels = tabletCell()
    val box = pixels.box
    val bar = rectsOf(LIGHT_HORIZONTAL, pixels)
    assertEquals(box.left, bar.minOf { rect -> rect.left })
    assertEquals(box.right, bar.maxOf { rect -> rect.right })
    val stem = rectsOf(LIGHT_VERTICAL, pixels)
    assertEquals(box.top, stem.minOf { rect -> rect.top })
    assertEquals(box.bottom, stem.maxOf { rect -> rect.bottom })
  }

  /**
   * Two rows of the same glyph name one scanline at their boundary: rounded independently, 561.2 +
   * 30.77 is 591.97 on both sides. A stroke ending mid-scanline would cover it with its neighbour
   * only part each, which composites to ~0.82 of the ink and reads as a dim line across the join.
   */
  @Test
  fun twoStackedCellsShareTheirBoundaryScanline() {
    val rows = (0..4).map { row -> CellPixels(0f, row * CELL_HEIGHT, CELL_WIDTH, CELL_HEIGHT) }
    for ((upper, lower) in rows.zipWithNext()) assertEquals(upper.bottom, lower.top)
  }

  /**
   * A block's every edge is a whole pixel: a fractional edge against a differently shaped
   * neighbour composites two half-covered pixels into a dim column - the seam a `█` beside a `▀`
   * left on the device.
   */
  @Test
  fun aBlockShapesEdgesFallOnWholePixels() {
    val pixels = tabletCell()
    for (codePoint in 0x2580..0x259F) {
      val shapes = requireNotNull(CellGlyphs.inkOf(codePoint)) { "U+${codePoint.toString(16)} has no ink" }
      val rects = pixels.inkRects(shapes)
      val edges = rects.flatMap { listOf(it.left, it.top, it.right, it.bottom) }
      for (edge in edges) {
        val whole = edge.toInt()
        assertEquals("U+${codePoint.toString(16)} has an edge off the pixel grid: $edge", whole.toFloat(), edge)
      }
    }
  }

  /** Adjacent cells' boxes share one whole pixel boundary column, whichever shape each holds. */
  @Test
  fun adjacentCellsShareOneBoundaryColumn() {
    val cells = (0..12).map { column ->
      CellPixels.covering(startColumn = column, cellCount = 1, row = 0, cell = PHONE_CELL)
    }
    for ((left, right) in cells.zipWithNext()) {
      assertEquals(left.right, right.left)
    }
    val fullBlock = requireNotNull(CellGlyphs.inkOf(0x2588))
    val upperHalf = requireNotNull(CellGlyphs.inkOf(0x2580))
    val fullRects = cells[0].inkRects(fullBlock)
    val upperRects = cells[1].inkRects(upperHalf)
    val full = fullRects.single()
    val upper = upperRects.single()
    assertEquals(full.right, upper.left)
  }

  /** A double line is two light strokes with one light stroke's gap between them, as `═` is drawn. */
  @Test
  fun aDoubleStrokeIsTwoStrokesWithALightGap() {
    val pixels = tabletCell()
    val light = pixels.light
    val rects = rectsOf(DOUBLE_HORIZONTAL, pixels)
    val upper = rects.filter { rect -> rect.bottom <= pixels.centreY }
    val lower = rects.filter { rect -> rect.top >= pixels.centreY }
    assertTrue("U+2550 draws no upper stroke: $rects", upper.isNotEmpty())
    assertTrue("U+2550 draws no lower stroke: $rects", lower.isNotEmpty())
    for (rect in upper + lower) assertEquals(light.toFloat(), rect.height)
    val gap = lower.minOf { rect -> rect.top } - upper.maxOf { rect -> rect.bottom }
    assertEquals(light.toFloat(), gap)
  }

  /** An L-corner's two strokes overlap in the corner square, so no antialiased seam sits inside it. */
  @Test
  fun aCornerFillsItsJoint() {
    val pixels = tabletCell()
    val rects = rectsOf(LIGHT_UP_AND_RIGHT, pixels)
    assertEquals(2, rects.size)
    val corner = rects[0].intersect(rects[1])
    assertTrue("the corner's strokes do not meet: $corner", corner.width > 0f && corner.height > 0f)
  }

  /** No arm paints outside its cell, or a box would draw over the text beside it. */
  @Test
  fun noArmLeavesItsCell() {
    val pixels = tabletCell()
    val box = pixels.box
    for (codePoint in FIRST_BOX..LAST_BOX) {
      val arms = CellGlyphs.armsOf(codePoint) ?: continue
      for (rect in pixels.rectsOf(arms)) {
        val named = "U+${codePoint.toString(16)}"
        assertTrue("$named leaves its cell: $rect", rect.left >= box.left)
        assertTrue("$named leaves its cell: $rect", rect.top >= box.top)
        assertTrue("$named leaves its cell: $rect", rect.right <= box.right)
        assertTrue("$named leaves its cell: $rect", rect.bottom <= box.bottom)
        assertTrue("$named is empty: $rect", rect.width > 0f && rect.height > 0f)
      }
    }
  }

  /** A corner's radius is the distance from the cell's centre to its nearer side edge. */
  @Test
  fun aCornersRadiusIsTheCellsCentreToItsNearerEdge() {
    val pixels = tabletCell()
    val box = pixels.box
    val toTheLeft = pixels.centreX - box.left
    val toTheRight = box.right - pixels.centreX
    assertEquals(minOf(toTheLeft, toTheRight), pixels.arcRadius)
  }

  /**
   * A corner's ink enters and leaves on the two edges its Unicode name states, so it continues the
   * line above or below it and the line beside it: `╭` is DOWN AND RIGHT. A corner anchored on the
   * wrong edges would break the box at every turn.
   */
  @Test
  fun aCornersArmsLeaveOnTheEdgesItsNameStates() {
    val pixels = tabletCell()
    assertCorner(BoxArc.DownRight, pixels, entersAt = pixels.bottom, leavesAt = pixels.right)
    assertCorner(BoxArc.DownLeft, pixels, entersAt = pixels.bottom, leavesAt = pixels.left)
    assertCorner(BoxArc.UpLeft, pixels, entersAt = pixels.top, leavesAt = pixels.left)
    assertCorner(BoxArc.UpRight, pixels, entersAt = pixels.top, leavesAt = pixels.right)
  }

  /**
   * A corner's arc starts where the arm from the vertical edge ends and finishes where the arm to the
   * side edge begins, so the three pieces stroke as one line. An angle naming the other end of the
   * circle makes `forceMoveTo = false` draw a diagonal to the far side instead - which is what `╮` and
   * `╰` did while the edge test above passed on their two anchors alone.
   */
  @Test
  fun aCornersArcJoinsTheArmsEitherSideOfIt() {
    val pixels = tabletCell()
    for (arc in BoxArc.entries) {
      val corner = pixels.cornerOf(arc)
      val entersAt = corner.from
      val leavesAt = corner.to
      val start = corner.startPoint()
      val end = corner.endPoint()
      assertEquals("$arc's arc starts off the arm it enters by", entersAt.x, start.x, ARM_SLACK)
      assertEquals("$arc's arc ends off the arm it leaves by", leavesAt.y, end.y, ARM_SLACK)
    }
  }

  /** Every point the corner's quarter circle passes through is inside the cell, so no corner paints a neighbour. */
  @Test
  fun aCornersCurveStaysInsideItsCell() {
    val pixels = tabletCell()
    val box = pixels.box
    for (arc in BoxArc.entries) {
      val corner = pixels.cornerOf(arc)
      val circle = corner.circle
      val radius = circle.width / 2f
      val centreX = circle.left + radius
      val centreY = circle.top + radius
      for (step in 0..SWEEP_STEPS) {
        val angle = Math.toRadians((corner.startAngle + corner.sweepAngle * step / SWEEP_STEPS).toDouble())
        val x = centreX + radius * cos(angle).toFloat()
        val y = centreY + radius * sin(angle).toFloat()
        assertTrue("$arc leaves its cell at ($x, $y)", x >= box.left - TRIG_SLACK)
        assertTrue("$arc leaves its cell at ($x, $y)", x <= box.right + TRIG_SLACK)
        assertTrue("$arc leaves its cell at ($x, $y)", y >= box.top - TRIG_SLACK)
        assertTrue("$arc leaves its cell at ($x, $y)", y <= box.bottom + TRIG_SLACK)
      }
    }
  }

  /** One corner's ink starts on [entersAt]'s edge row and ends on [leavesAt]'s edge column. */
  private fun assertCorner(arc: BoxArc, pixels: CellPixels, entersAt: Int, leavesAt: Int) {
    val corner = pixels.cornerOf(arc)
    val from = corner.from
    val to = corner.to
    assertEquals("$arc enters the cell on the wrong edge", entersAt.toFloat(), from.y)
    assertEquals("$arc leaves the cell on the wrong edge", leavesAt.toFloat(), to.x)
  }

  /** The rectangles [codePoint] fills, drawn in [pixels]' cell. */
  private fun rectsOf(codePoint: Int, pixels: CellPixels): List<Rect> {
    val arms = requireNotNull(CellGlyphs.armsOf(codePoint)) { "U+${codePoint.toString(16)} has no arms" }
    return pixels.rectsOf(arms)
  }

  private fun tabletCell(): CellPixels = CellPixels(left = 0f, top = 0f, width = CELL_WIDTH, height = CELL_HEIGHT)

  private companion object {
    /** `SM-X216B`'s own cell: 14.81 px wide, 30.77 px tall, so no edge falls on a whole pixel. */
    const val CELL_WIDTH = 14.81f
    const val CELL_HEIGHT = 30.77f

    /** A phone's cell box: the fractional width that made the seam visible. */
    val PHONE_CELL = Size(width = 23.26f, height = 47.25f)

    const val FIRST_BOX = 0x2500
    const val LAST_BOX = 0x257F

    const val LIGHT_HORIZONTAL = 0x2500
    const val LIGHT_VERTICAL = 0x2502
    const val LIGHT_UP_AND_RIGHT = 0x2514
    const val DOUBLE_HORIZONTAL = 0x2550

    /** Points sampled along a corner's quarter circle. */
    const val SWEEP_STEPS = 8

    /** The angles are derived from the corner's own geometry, so the join is exact: this is float noise. */
    const val ARM_SLACK = 0.01f

    /** The last bits of a radian cosine: `cos(270 deg)` is -1.8e-16, a millionth of a pixel here. */
    const val TRIG_SLACK = 1e-3f
  }
}
