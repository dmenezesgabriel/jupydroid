package com.jupydroid.app.ui.terminal

/**
 * The ink one cell holds, as shapes in fractions of that cell: `0f` its leading/top edge, `1f` its
 * trailing/bottom one. Fractions rather than pixels because a cell's pixel size is measured per
 * device and per font size, and a shape is the same shape in all of them.
 */
sealed interface GlyphInk {
  /**
   * A filled rectangle, [left]–[right] across and [top]–[bottom] down, at [alpha] of the run's
   * foreground colour - a shade block is the whole cell at a quarter, and nothing else needs an
   * alpha.
   */
  data class Filled(val left: Float, val top: Float, val right: Float, val bottom: Float, val alpha: Float = 1f) :
    GlyphInk
}

/**
 * The code points the terminal draws itself instead of taking from the font: the block elements,
 * U+2580–U+259F.
 *
 * **Why the font cannot draw these.** The terminal's family holds no block element, so Android
 * substitutes a fallback whose advance is 0.708 em against the cell's 0.600 em, and whose ink for a
 * full block is 1.213 em tall inside a 1.3077 em row - 29 px against 31 on `SM-X216B`. Drawn as
 * runs, the blocks step at the fallback's advance and leave a 2 px seam between one row and the next
 * (ADR-0219 measured both). A block is a rectangle by definition, so the terminal draws it as one:
 * `█` is exactly the cell, which is what makes two stacked rows meet. xterm.js draws the same class
 * the same way through its WebGL addon's `customGlyphs` (VS Code's
 * `terminal.integrated.customGlyphs`, `vscode@3f3380c6
 * src/vs/workbench/contrib/terminal/common/terminalConfiguration.ts:574-585`), and
 * omalauncher@6b30eec9's `BoxDrawing.kt` is the reference this table was checked against.
 *
 * ```
 * val ink = CellGlyphs.inkOf('█'.code)   // [Filled(0f, 0f, 1f, 1f)]
 * val seam = CellGlyphs.drawsItself('│'.code)   // false until the box-drawing half lands
 * ```
 */
object CellGlyphs {
  /**
   * Whether [codePoint]'s ink is the terminal's to draw - the question the run walk asks per glyph,
   * answered without building a shape so a redraw stays allocation-free for ordinary text.
   */
  fun drawsItself(codePoint: Int): Boolean = codePoint in UPPER_HALF..LAST_QUADRANT

  /** The shapes [codePoint] fills in its cell, or `null` when the font draws it. */
  fun inkOf(codePoint: Int): List<GlyphInk>? = SHAPES[codePoint]

  /** The cell's four quarters, in the order the quadrant bits read them: upper left first. */
  private val QUADRANTS = listOf(
    filled(right = HALF, bottom = HALF),
    filled(left = HALF, bottom = HALF),
    filled(top = HALF, right = HALF),
    filled(left = HALF, top = HALF),
  )

  /**
   * Each quadrant block's four bits, upper left first, as Unicode orders them: `▖` is lower left
   * (`0b0010`), `▟` the other three (`0b0111`).
   */
  private val QUADRANT_BITS = intArrayOf(
    0b0010,
    0b0001,
    0b1000,
    0b1011,
    0b1001,
    0b1110,
    0b1101,
    0b0100,
    0b0110,
    0b0111,
  )

  /** The table itself, keyed by code point: one literal entry per block element, no arithmetic to re-derive. */
  private val SHAPES: Map<Int, List<GlyphInk>> = mapOf(
    UPPER_HALF to listOf(filled(bottom = HALF)),
    LOWER_ONE_EIGHTH to listOf(filled(top = SEVEN_EIGHTHS)),
    LOWER_ONE_QUARTER to listOf(filled(top = THREE_QUARTERS)),
    LOWER_THREE_EIGHTHS to listOf(filled(top = FIVE_EIGHTHS)),
    LOWER_HALF to listOf(filled(top = HALF)),
    LOWER_FIVE_EIGHTHS to listOf(filled(top = THREE_EIGHTHS)),
    LOWER_THREE_QUARTERS to listOf(filled(top = ONE_QUARTER)),
    LOWER_SEVEN_EIGHTHS to listOf(filled(top = ONE_EIGHTH)),
    FULL_BLOCK to listOf(filled()),
    LEFT_SEVEN_EIGHTHS to listOf(filled(right = SEVEN_EIGHTHS)),
    LEFT_THREE_QUARTERS to listOf(filled(right = THREE_QUARTERS)),
    LEFT_FIVE_EIGHTHS to listOf(filled(right = FIVE_EIGHTHS)),
    LEFT_HALF to listOf(filled(right = HALF)),
    LEFT_THREE_EIGHTHS to listOf(filled(right = THREE_EIGHTHS)),
    LEFT_ONE_QUARTER to listOf(filled(right = ONE_QUARTER)),
    LEFT_ONE_EIGHTH to listOf(filled(right = ONE_EIGHTH)),
    RIGHT_HALF to listOf(filled(left = HALF)),
    LIGHT_SHADE to listOf(filled(alpha = ONE_QUARTER)),
    MEDIUM_SHADE to listOf(filled(alpha = HALF)),
    DARK_SHADE to listOf(filled(alpha = THREE_QUARTERS)),
    UPPER_ONE_EIGHTH to listOf(filled(bottom = ONE_EIGHTH)),
    RIGHT_ONE_EIGHTH to listOf(filled(left = SEVEN_EIGHTHS)),
    FIRST_QUADRANT to quadrantsOf(FIRST_QUADRANT),
    FIRST_QUADRANT + 1 to quadrantsOf(FIRST_QUADRANT + 1),
    FIRST_QUADRANT + 2 to quadrantsOf(FIRST_QUADRANT + 2),
    FIRST_QUADRANT + 3 to quadrantsOf(FIRST_QUADRANT + 3),
    FIRST_QUADRANT + 4 to quadrantsOf(FIRST_QUADRANT + 4),
    FIRST_QUADRANT + 5 to quadrantsOf(FIRST_QUADRANT + 5),
    FIRST_QUADRANT + 6 to quadrantsOf(FIRST_QUADRANT + 6),
    FIRST_QUADRANT + 7 to quadrantsOf(FIRST_QUADRANT + 7),
    FIRST_QUADRANT + 8 to quadrantsOf(FIRST_QUADRANT + 8),
    FIRST_QUADRANT + 9 to quadrantsOf(FIRST_QUADRANT + 9),
  )

  /** The quarters a quadrant block's Unicode name states, one [Filled] each. */
  private fun quadrantsOf(codePoint: Int): List<GlyphInk> {
    val bits = QUADRANT_BITS[codePoint - FIRST_QUADRANT]
    return QUADRANTS.filterIndexed { index, _ -> bits and (1 shl (LAST_QUADRANT_BIT - index)) != 0 }
  }

  private fun filled(
    left: Float = 0f,
    top: Float = 0f,
    right: Float = 1f,
    bottom: Float = 1f,
    alpha: Float = 1f,
  ): GlyphInk.Filled = GlyphInk.Filled(left = left, top = top, right = right, bottom = bottom, alpha = alpha)

  /** Halves, quarters and eighths are exact in binary, so a fraction here is the glyph's own edge. */
  private const val ONE_EIGHTH = 1f / 8f
  private const val ONE_QUARTER = 0.25f
  private const val THREE_EIGHTHS = 3f / 8f
  private const val HALF = 0.5f
  private const val FIVE_EIGHTHS = 5f / 8f
  private const val THREE_QUARTERS = 0.75f
  private const val SEVEN_EIGHTHS = 7f / 8f

  private const val UPPER_HALF = 0x2580
  private const val LOWER_ONE_EIGHTH = 0x2581
  private const val LOWER_ONE_QUARTER = 0x2582
  private const val LOWER_THREE_EIGHTHS = 0x2583
  private const val LOWER_HALF = 0x2584
  private const val LOWER_FIVE_EIGHTHS = 0x2585
  private const val LOWER_THREE_QUARTERS = 0x2586
  private const val LOWER_SEVEN_EIGHTHS = 0x2587
  private const val FULL_BLOCK = 0x2588
  private const val LEFT_SEVEN_EIGHTHS = 0x2589
  private const val LEFT_THREE_QUARTERS = 0x258A
  private const val LEFT_FIVE_EIGHTHS = 0x258B
  private const val LEFT_HALF = 0x258C
  private const val LEFT_THREE_EIGHTHS = 0x258D
  private const val LEFT_ONE_QUARTER = 0x258E
  private const val LEFT_ONE_EIGHTH = 0x258F
  private const val RIGHT_HALF = 0x2590
  private const val LIGHT_SHADE = 0x2591
  private const val MEDIUM_SHADE = 0x2592
  private const val DARK_SHADE = 0x2593
  private const val UPPER_ONE_EIGHTH = 0x2594
  private const val RIGHT_ONE_EIGHTH = 0x2595
  private const val FIRST_QUADRANT = 0x2596
  private const val LAST_QUADRANT = 0x259F
  private const val LAST_QUADRANT_BIT = 3
}
