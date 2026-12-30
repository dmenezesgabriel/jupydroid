package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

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
   * The rectangles [shapes] fill inside this box, in whole pixels.
   *
   * A block is a share of its cell, so its edges are fractions of the cell's pixel box; rounding
   * each edge to the pixel grid is what makes a block meet a differently shaped neighbour on one
   * column as two strokes already do (ADR-0229): fractional edges leaving a 1 px antialiased seam
   * at every `█` beside a `▀`.
   */
  fun inkRects(shapes: List<GlyphInk>): List<Rect> = shapes.map { shape ->
    val filled = shape as GlyphInk.Filled
    Rect(
      left = edge(left, right, filled.left).toFloat(),
      top = edge(top, bottom, filled.top).toFloat(),
      right = edge(left, right, filled.right).toFloat(),
      bottom = edge(top, bottom, filled.bottom).toFloat(),
    )
  }

  /** One shape edge on the pixel grid: [fraction] of the way from the box's integer edge [from]. */
  private fun edge(from: Int, to: Int, fraction: Float): Int = (from + fraction * (to - from)).roundToInt()

  /**
   * Where the corner [arc] inks: the cell edge its first arm leaves, the quarter circle it turns on,
   * and the edge its second arm leaves. The two edges are the ones its Unicode name states - `╭` is
   * LIGHT ARC DOWN AND RIGHT - so the curve continues the lines either side of it.
   */
  fun cornerOf(arc: BoxArc): CornerArc = when (arc) {
    BoxArc.DownRight -> corner(fromY = bottom, toX = right)
    BoxArc.DownLeft -> corner(fromY = bottom, toX = left)
    BoxArc.UpLeft -> corner(fromY = top, toX = left)
    BoxArc.UpRight -> corner(fromY = top, toX = right)
  }

  /** One corner's two anchors: the arm in from a vertical edge, and the arm out to a side. */
  private fun corner(fromY: Int, toX: Int): CornerArc = CornerArc.enteringAt(
    from = Offset(centreX.toFloat(), fromY.toFloat()),
    to = Offset(toX.toFloat(), centreY.toFloat()),
    radius = arcRadius,
  )

  companion object {
    /**
     * The pixel box a run of [cellCount] cells from [startColumn] in [row] covers, its edges
     * rounded from the cell grid itself. Two runs meeting at a column or row name the same whole
     * pixel edge because both compute it from that integer index.
     */
    fun covering(startColumn: Int, cellCount: Int, row: Int, cell: Size): CellPixels {
      val left = (startColumn * cell.width).roundToInt()
      val right = ((startColumn + cellCount) * cell.width).roundToInt()
      val top = (row * cell.height).roundToInt()
      val bottom = ((row + 1) * cell.height).roundToInt()
      return CellPixels(left.toFloat(), top.toFloat(), (right - left).toFloat(), (bottom - top).toFloat())
    }

    private const val EIGHTH_OF_THE_CELL = 8f

    /** The four edges as a Compose box, for the comparisons a caller makes against the cell. */
    fun pixelBox(left: Int, top: Int, right: Int, bottom: Int): Rect =
      Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
  }
}

/**
 * One rounded corner's ink: the point it enters the cell at, the circle it turns through, the angle
 * that circle starts at and the signed turn it makes, and the point it leaves the cell at - what
 * `InkDrawing` strokes as one path.
 *
 * The angles are derived from the two anchors rather than named per corner: the arc has to start on
 * the vertical line its entering arm runs on and end on the horizontal line its leaving arm runs on,
 * and a constant naming the other end of the circle turns the stroke into a diagonal across the cell
 * (`CellPixelsTest.aCornersArcJoinsTheArmsEitherSideOfIt`).
 */
internal class CornerArc(
  val from: Offset,
  val circle: Rect,
  val startAngle: Float,
  val sweepAngle: Float,
  val to: Offset,
) {
  /** Where the arc begins, on [circle] at [startAngle]. */
  fun startPoint(): Offset = pointAt(startAngle)

  /** Where the arc ends, one [sweepAngle] round [circle]. */
  fun endPoint(): Offset = pointAt(startAngle + sweepAngle)

  private fun pointAt(angle: Float): Offset {
    val radius = circle.width / 2f
    val radians = Math.toRadians(angle.toDouble())
    return Offset(
      circle.left + radius + radius * cos(radians).toFloat(),
      circle.top + radius + radius * sin(radians).toFloat(),
    )
  }

  companion object {
    /**
     * The corner whose arms enter at [from] and leave at [to], turning on a circle of [radius] in
     * that quadrant: the circle's centre sits one radius to the side [to] leaves toward and one
     * radius above or below [to], which puts its arc exactly between the two arms.
     */
    fun enteringAt(from: Offset, to: Offset, radius: Float): CornerArc {
      val centreX = when (to.x > from.x) {
        true -> from.x + radius
        false -> from.x - radius
      }
      val centreY = when (from.y > to.y) {
        true -> to.y + radius
        false -> to.y - radius
      }
      val circle = Rect(centreX - radius, centreY - radius, centreX + radius, centreY + radius)
      val startAngle = when (to.x > from.x) {
        true -> HALF_TURN
        false -> 0f
      }
      val endAngle = when (from.y < to.y) {
        true -> QUARTER_TURN
        false -> THREE_QUARTER_TURN
      }
      return CornerArc(from, circle, startAngle, signedTurn(startAngle, endAngle), to)
    }

    /** The turn from [startAngle] to [endAngle] the short way round: a corner's is a quarter, either sign. */
    private fun signedTurn(startAngle: Float, endAngle: Float): Float {
      val turn = (endAngle - startAngle).rem(FULL_TURN)
      return when (turn > HALF_TURN) {
        true -> turn - FULL_TURN
        false -> turn
      }
    }

    private const val FULL_TURN = 360f
    private const val HALF_TURN = 180f
    private const val QUARTER_TURN = 90f
    private const val THREE_QUARTER_TURN = 270f
  }
}
