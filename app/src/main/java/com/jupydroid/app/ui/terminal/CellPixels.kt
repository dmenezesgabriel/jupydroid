package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * One cell's box in whole pixels, and the rectangles a box-drawing glyph's arms fill inside it.
 *
 * **Why whole pixels, when the block half works in fractions.** A block is a share of its cell, so
 * a fraction is the shape; a stroke is a line at a pixel grid, so rounding is the shape. The tablet's
 * cell is 14.81 x 30.77 px, and a stroke's end would otherwise fall inside a scanline: the row above
 * and the row below would then cover that scanline only part each, which composites to about 0.82 of
 * the ink and reads as a dim line across the very join a box drawing exists to show. Rounded, two
 * stacked cells name one integer edge and the join is exact; a light stroke is also the two pixels
 * it measures as, not a blur over three (ADR-0229).
 *
 * Thickness is a share of the cell's **width on both axes**, because a light `─` and a light `│` are
 * one weight in every font: an eighth of a 30.77 px height would come out twice an eighth of the
 * width, and a box's top border heavier than its sides.
 *
 * ```
 * val cells = CellPixels(left = 0f, top = 0f, width = 14.81f, height = 30.77f)
 * cells.rectsOf(CellGlyphs.armsOf('┃'.code)!!)   // one 4 x 31 px stem, top to bottom of the cell
 * ```
 */
internal class CellPixels(left: Float, top: Float, width: Float, height: Float) {
  /** The cell's own edges, on the pixel grid. */
  val left: Int = left.roundToInt()
  val top: Int = top.roundToInt()
  val right: Int = (left + width).roundToInt()
  val bottom: Int = (top + height).roundToInt()

  /** The cell's own box on the pixel grid: what a rect from [rectsOf] is measured against. */
  val box: Rect = pixelBox(this.left, this.top, this.right, this.bottom)

  /** Where a glyph's arms meet: the cell's middle, itself on a pixel. */
  val centreX: Int = (this.left + right) / 2
  val centreY: Int = (this.top + bottom) / 2

  /** A light stroke: an eighth of the cell's width, and never thinner than a pixel. */
  val light: Int = max(1, ((right - this.left) / EIGHTH_OF_THE_CELL).roundToInt())

  /** A heavy stroke: twice a light one, so an arm's weight is one of two numbers. */
  val heavy: Int = light * 2

  /** A corner arc's radius: the cell's centre to its nearest edge, so a corner's ink stays inside it. */
  val arcRadius: Float = minOf(centreX - this.left, right - centreX, centreY - this.top, bottom - centreY).toFloat()

  /**
   * The rectangles [arms] fills: one per arm, two for a double one, each reaching from the cell's
   * edge to the centre and past it far enough to fill the joint its neighbour makes there.
   */
  fun rectsOf(arms: BoxArms): List<Rect> {
    val reachX = max(reachOf(arms.up), reachOf(arms.down))
    val reachY = max(reachOf(arms.left), reachOf(arms.right))
    val rects = mutableListOf<Rect>()
    if (arms.up != ArmWeight.NONE) rects += vertical(arms.up, top.toFloat(), centreY + reachY)
    if (arms.down != ArmWeight.NONE) rects += vertical(arms.down, centreY - reachY, bottom.toFloat())
    if (arms.left != ArmWeight.NONE) rects += horizontal(arms.left, left.toFloat(), centreX + reachX)
    if (arms.right != ArmWeight.NONE) rects += horizontal(arms.right, centreX - reachX, right.toFloat())
    return rects
  }

  /** One vertical arm over [from]–[to]: a stroke of its weight, or a double line's two. */
  private fun vertical(weight: ArmWeight, from: Float, to: Float): List<Rect> {
    val half = light / 2f
    if (weight == ArmWeight.DOUBLE) {
      return listOf(
        Rect(centreX - light - half, from, centreX - light + half, to),
        Rect(centreX + light - half, from, centreX + light + half, to),
      )
    }
    val thickness = thicknessOf(weight) / 2f
    return listOf(Rect(centreX - thickness, from, centreX + thickness, to))
  }

  /** One horizontal arm over [from]–[to], as its vertical sibling. */
  private fun horizontal(weight: ArmWeight, from: Float, to: Float): List<Rect> {
    val half = light / 2f
    if (weight == ArmWeight.DOUBLE) {
      return listOf(
        Rect(from, centreY - light - half, to, centreY - light + half),
        Rect(from, centreY + light - half, to, centreY + light + half),
      )
    }
    val thickness = thicknessOf(weight) / 2f
    return listOf(Rect(from, centreY - thickness, to, centreY + thickness))
  }

  /** How thick one stroke of [weight] is, in pixels: a double line's stroke is a light one. */
  private fun thicknessOf(weight: ArmWeight): Float = when (weight) {
    ArmWeight.HEAVY -> heavy.toFloat()
    ArmWeight.NONE, ArmWeight.LIGHT, ArmWeight.DOUBLE -> light.toFloat()
  }

  /**
   * How far an arm of [weight] reaches past the centre: half a single stroke, or far enough to cover a
   * double line's far stroke - which is what makes `╪`'s single vertical cross both of its horizontals.
   */
  private fun reachOf(weight: ArmWeight): Float = when (weight) {
    ArmWeight.NONE -> 0f
    ArmWeight.DOUBLE -> light + light / 2f
    ArmWeight.LIGHT, ArmWeight.HEAVY -> thicknessOf(weight) / 2f
  }

  /**
   * Where the corner [arc] inks: the cell edge its first arm leaves, the quarter circle it turns on,
   * and the edge its second arm leaves. The two edges are the ones its Unicode name states - `╭` is
   * LIGHT ARC DOWN AND RIGHT - so the curve continues the lines either side of it.
   */
  fun cornerOf(arc: BoxArc): CornerArc = when (arc) {
    BoxArc.DownRight -> corner(fromY = bottom, toX = right, startAngle = 180f)
    BoxArc.DownLeft -> corner(fromY = bottom, toX = left, startAngle = 270f)
    BoxArc.UpLeft -> corner(fromY = top, toX = left, startAngle = 0f)
    BoxArc.UpRight -> corner(fromY = top, toX = right, startAngle = 90f)
  }

  /** One corner's three anchors: in from a vertical edge, round a circle in that quadrant, out to a side. */
  private fun corner(fromY: Int, toX: Int, startAngle: Float): CornerArc {
    val nearX = when (toX == right) {
      true -> centreX.toFloat()
      false -> centreX - 2 * arcRadius
    }
    val nearY = when (fromY == bottom) {
      true -> centreY.toFloat()
      false -> centreY - 2 * arcRadius
    }
    val from = Offset(centreX.toFloat(), fromY.toFloat())
    val to = Offset(toX.toFloat(), centreY.toFloat())
    return CornerArc(
      from = from,
      circle = Rect(nearX, nearY, nearX + 2 * arcRadius, nearY + 2 * arcRadius),
      startAngle = startAngle,
      to = to,
    )
  }

  private companion object {
    const val EIGHTH_OF_THE_CELL = 8f

    /** The four edges as a Compose box, for the comparisons a caller makes against the cell. */
    fun pixelBox(left: Int, top: Int, right: Int, bottom: Int): Rect =
      Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
  }
}

/**
 * One rounded corner's ink: the point it enters the cell at, the circle it turns through, the angle
 * that circle starts at, and the point it leaves the cell at - what `InkDrawing` strokes as one path.
 */
internal class CornerArc(val from: Offset, val circle: Rect, val startAngle: Float, val to: Offset)
