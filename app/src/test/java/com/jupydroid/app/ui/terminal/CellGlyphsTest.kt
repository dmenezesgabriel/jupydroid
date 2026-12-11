package com.jupydroid.app.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The block elements (U+2580–259F) the terminal draws itself, as fractions of one cell.
 *
 * What a person sees is asserted at the pixel by `TerminalBlockSeamsTest` on the committed splash;
 * this holds the table's own shape, which is what a red pixel test is diagnosed from - a full block
 * that is not the whole cell is a seam no device reading explains by itself.
 *
 * The fractions are exact in binary (halves, quarters and eighths), so they are compared exactly:
 * a table entry written as `0.66f` for two thirds would be a different glyph, not a rounding.
 */
class CellGlyphsTest {
  /** A block that fills its cell is what closes the seam between two stacked rows. */
  @Test
  fun theFullBlockIsTheWholeCell() {
    assertEquals(listOf(GlyphInk.Filled(left = 0f, top = 0f, right = 1f, bottom = 1f)), CellGlyphs.inkOf(FULL_BLOCK))
  }

  /** Each half block covers its own half and leaves the other to whatever is beneath it. */
  @Test
  fun aHalfBlockCoversItsOwnHalf() {
    assertEquals(listOf(filled(top = 0f, bottom = HALF)), CellGlyphs.inkOf(UPPER_HALF))
    assertEquals(listOf(filled(top = HALF, bottom = 1f)), CellGlyphs.inkOf(LOWER_HALF))
    assertEquals(listOf(filled(right = HALF)), CellGlyphs.inkOf(LEFT_HALF))
    assertEquals(listOf(filled(left = HALF)), CellGlyphs.inkOf(RIGHT_HALF))
  }

  /**
   * `▁▂▃▄▅▆▇█` grow upward from the row's bottom by one eighth each, so the eighth a glyph does not
   * cover is its own top edge - the boundary a stacked bar's steps meet on.
   */
  @Test
  fun theLowerEighthsGrowUpward() {
    val tops = (LOWER_ONE_EIGHTH..FULL_BLOCK).map { block -> inkTop(block) }
    assertEquals((1..8).map { step -> 1f - step / 8f }, tops)
    val steps = tops.zipWithNext()
    assertTrue("the last of them is the full block", steps.all { (above, below) -> below < above })
  }

  /** `▉▊▋▌▍▎▏` narrow from the left edge by one eighth each. */
  @Test
  fun theLeftEighthsNarrowFromTheLeftEdge() {
    val rights = (LEFT_SEVEN_EIGHTHS..LEFT_ONE_EIGHTH).map { block -> inkRight(block) }
    assertEquals((1..7).map { step -> 1f - step / 8f }, rights)
  }

  /** `▔` is the cell's top eighth and `▕` its right eighth - the two one-eighth blocks that are not last. */
  @Test
  fun theOneEighthBlocksTakeTheirOwnEdge() {
    assertEquals(listOf(filled(bottom = ONE_EIGHTH)), CellGlyphs.inkOf(UPPER_ONE_EIGHTH))
    assertEquals(listOf(filled(left = 1f - ONE_EIGHTH)), CellGlyphs.inkOf(RIGHT_ONE_EIGHTH))
  }

  /** A shade is the whole cell at a quarter, a half and three quarters: the background shows through. */
  @Test
  fun theShadesAreTheWholeCellAtTheirAlpha() {
    assertEquals(listOf(filled(alpha = 0.25f)), CellGlyphs.inkOf(LIGHT_SHADE))
    assertEquals(listOf(filled(alpha = 0.5f)), CellGlyphs.inkOf(MEDIUM_SHADE))
    assertEquals(listOf(filled(alpha = 0.75f)), CellGlyphs.inkOf(DARK_SHADE))
  }

  /** Each quadrant block fills the quarters its own name states, and nothing else. */
  @Test
  fun theQuadrantsFillWhatTheirNamesState() {
    for ((codePoint, quadrants) in QUADRANTS) {
      val drawn = CellGlyphs.inkOf(codePoint).orEmpty().toSet()
      assertEquals("U+${codePoint.toString(16)}", quadrants, drawn)
    }
  }

  /** No entry may reach outside its cell, or a block would paint a neighbour's background. */
  @Test
  fun noInkLeavesItsCell() {
    for (codePoint in FIRST_BLOCK..LAST_BLOCK) {
      val ink = CellGlyphs.inkOf(codePoint).orEmpty()
      assertTrue("U+${codePoint.toString(16)} draws nothing", ink.isNotEmpty())
      for (shape in ink) {
        val rect = shape as GlyphInk.Filled
        assertTrue("U+${codePoint.toString(16)} leaves its cell: $rect", rect.left >= 0f && rect.top >= 0f)
        assertTrue("U+${codePoint.toString(16)} leaves its cell: $rect", rect.right <= 1f && rect.bottom <= 1f)
        assertTrue("U+${codePoint.toString(16)} is empty: $rect", rect.left < rect.right && rect.top < rect.bottom)
        assertTrue("U+${codePoint.toString(16)} has no ink: $rect", rect.alpha > 0f && rect.alpha <= 1f)
      }
    }
  }

  /**
   * The class is the block elements and no more: an ordinary letter, braille and an emoji stay with
   * the font, which `drawIntoColumns` scales into their columns (ADR-0219).
   */
  @Test
  fun everythingElseIsTheFonts() {
    for (codePoint in intArrayOf('A'.code, SPACE, 0x2801, 0x28FF, 0x1F600, 0xFFFF)) {
      assertNull("U+${codePoint.toString(16)} is not a block", CellGlyphs.inkOf(codePoint))
    }
  }

  /**
   * A shape may be repeated across a span of cells only when it reaches both of the cell's side
   * edges: one rectangle over `██` is the same ink as one block per cell, while one over `▌▌` would
   * paint the right halves neither glyph inks. The span rule is ADR-0228's, and this is its
   * condition - a half-width shape is drawn per cell, one antialiased column and all.
   */
  @Test
  fun onlyAShapeThatSpansTheCellWidthRepeatsAcrossCells() {
    assertTrue(filled().repeatsAcrossCells)
    assertTrue(filled(right = 1f).repeatsAcrossCells)
    assertTrue(filled(bottom = ONE_EIGHTH).repeatsAcrossCells)
    assertTrue(filled(alpha = 0.25f).repeatsAcrossCells)
    assertFalse(filled(right = HALF).repeatsAcrossCells)
    assertFalse(filled(left = HALF).repeatsAcrossCells)
    assertFalse(filled(left = ONE_EIGHTH, right = 1f - ONE_EIGHTH).repeatsAcrossCells)
    assertFalse(quad(left = 0f, top = 0f).repeatsAcrossCells)
  }

  /**
   * The cheap question the run walk asks per glyph agrees with the block table's own answer, across
   * the range this table owns. The union of all three tables - blocks, arms and arcs - is
   * `BoxDrawingArmsTest`'s.
   */
  @Test
  fun theRunWalksQuestionMatchesTheTable() {
    for (codePoint in FIRST_BLOCK..LAST_BLOCK) {
      assertEquals(
        "U+${codePoint.toString(16)}",
        CellGlyphs.inkOf(codePoint) != null,
        CellGlyphs.drawsItself(codePoint),
      )
    }
  }

  private fun filled(left: Float = 0f, top: Float = 0f, right: Float = 1f, bottom: Float = 1f, alpha: Float = 1f) =
    GlyphInk.Filled(left = left, top = top, right = right, bottom = bottom, alpha = alpha)

  private fun inkTop(codePoint: Int): Float = (CellGlyphs.inkOf(codePoint)?.single() as GlyphInk.Filled).top

  private fun inkRight(codePoint: Int): Float = (CellGlyphs.inkOf(codePoint)?.single() as GlyphInk.Filled).right

  private companion object {
    const val ONE_EIGHTH = 1f / 8f
    const val HALF = 0.5f

    const val FIRST_BLOCK = 0x2580
    const val LAST_BLOCK = 0x259F
    const val UPPER_HALF = 0x2580
    const val LOWER_ONE_EIGHTH = 0x2581
    const val LOWER_HALF = 0x2584
    const val FULL_BLOCK = 0x2588
    const val LEFT_SEVEN_EIGHTHS = 0x2589
    const val LEFT_HALF = 0x258C
    const val LEFT_ONE_EIGHTH = 0x258F
    const val RIGHT_HALF = 0x2590
    const val LIGHT_SHADE = 0x2591
    const val MEDIUM_SHADE = 0x2592
    const val DARK_SHADE = 0x2593
    const val UPPER_ONE_EIGHTH = 0x2594
    const val RIGHT_ONE_EIGHTH = 0x2595
    const val SPACE = 0x20

    /** The quadrant blocks, each with the quarters its Unicode name states. */
    val QUADRANTS: Map<Int, Set<GlyphInk.Filled>> = mapOf(
      0x2596 to setOf(quad(left = 0f, top = HALF)),
      0x2597 to setOf(quad(left = HALF, top = HALF)),
      0x2598 to setOf(quad(left = 0f, top = 0f)),
      0x2599 to setOf(quad(left = 0f, top = 0f), quad(left = 0f, top = HALF), quad(left = HALF, top = HALF)),
      0x259A to setOf(quad(left = 0f, top = 0f), quad(left = HALF, top = HALF)),
      0x259B to setOf(quad(left = 0f, top = 0f), quad(left = HALF, top = 0f), quad(left = 0f, top = HALF)),
      0x259C to setOf(quad(left = 0f, top = 0f), quad(left = HALF, top = 0f), quad(left = HALF, top = HALF)),
      0x259D to setOf(quad(left = HALF, top = 0f)),
      0x259E to setOf(quad(left = HALF, top = 0f), quad(left = 0f, top = HALF)),
      0x259F to setOf(quad(left = HALF, top = 0f), quad(left = 0f, top = HALF), quad(left = HALF, top = HALF)),
    )

    fun quad(left: Float, top: Float) =
      GlyphInk.Filled(left = left, top = top, right = left + HALF, bottom = top + HALF)
  }
}
