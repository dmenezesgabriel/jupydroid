package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.terminal.TerminalEmulator
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.app.ui.terminal.TerminalCanvas
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a reader sees of opencode's splash: every block glyph inside the cells its column owns.
 *
 * The font the terminal draws ASCII with holds no block or box-drawing code point, so those glyphs
 * come from a fallback whose advance is 0.708 em against a 0.600 em cell - 17.35 px against 14.81
 * on the tablet. Drawn at one cell per column, each such glyph lands 2.5 px further right than the
 * last, and across the logo's 38 columns a letter's blocks end six cells from where they belong:
 * the frames `docs/architecture.md` §11's `GAP-245` records show the letters overlapping and the
 * box's border dashes.
 *
 * These read the committed frame (`OpencodeSplash`) rather than a synthetic one, and sample pixels
 * rather than the drawing functions, so a rule that breaks the frame fails here and a refactor that
 * keeps the frame passes. The pixels asserted are the ones a person can point at: a block that
 * begins a letter starts at its own cell's left edge, the blank cell between two letters stays
 * blank, and the border stops where its last cell does.
 *
 * Proven red first on `SM-X216B`, the device whose fallback font draws these glyphs and whose
 * screenshots the report is: a device whose fallback agreed with the pitch would draw this frame
 * right without the rule.
 */
@RunWith(AndroidJUnit4::class)
class TerminalRunScaleTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  /**
   * The logo's first artifact: every block that begins a letter is drawn in its own cell. Its left
   * neighbour is a blank cell, so no other glyph can put ink in the cell's first pixels - before the
   * rule, the glyph starts 12.8 px into its cell at the eighth letter.
   */
  @Test
  fun theLogosBlocksStartInTheirOwnCells() {
    val frame = captureSplash()
    for (column in OpencodeSplash.LETTER_COLUMNS) {
      val left = frame.cellLeft(column)
      assertNotNull(
        "row ${OpencodeSplash.LOGO_ROW} column $column draws no ink in its first $CELL_EDGE_PROBE px: " +
          "its cell starts at $left, and the cell before it holds " +
          "${frame.inkSpan(OpencodeSplash.LOGO_ROW, left - CELL_EDGE_PROBE, left)}",
        frame.inkSpan(OpencodeSplash.LOGO_ROW, left, left + CELL_EDGE_PROBE),
      )
    }
  }

  /**
   * The gap between the logo's first two letters is one blank cell, and it stays blank: before the
   * rule the fourth block of the first letter is drawn 7.6 px past its cell and paints most of it.
   */
  @Test
  fun theBlankCellBetweenTwoLettersKeepsNoInk() {
    val frame = captureSplash()
    val gap = LETTER_GAP_COLUMN
    val from = frame.cellLeft(gap) + 1
    val to = frame.cellRight(gap) - 1
    assertNull(
      "row ${OpencodeSplash.LOGO_ROW} column $gap is blank in the frame but carries ink at " +
        "${frame.inkSpan(OpencodeSplash.LOGO_ROW, from, to)} - a neighbouring block overflowed its cell",
      frame.inkSpan(OpencodeSplash.LOGO_ROW, from, to),
    )
  }

  /**
   * The border is one `▀` per column, from column 3 to column 71, so its ink ends at its last cell's
   * right edge. Before the rule every `▀` was drawn at the fallback's 0.708 em advance: 59 of the 69
   * land inside the box and the rest run on past its right edge as a detached band - the report's
   * dashed row, whose dashes are the 17.35 px steps of the fallback's advance.
   */
  @Test
  fun thePromptBoxBorderEndsWithItsLastCell() {
    val frame = captureSplash()
    val ink = checkNotNull(frame.inkSpan(OpencodeSplash.BORDER_ROW, 0, frame.imageWidth)) {
      "row ${OpencodeSplash.BORDER_ROW} draws no ink at all"
    }
    val lastCellEnd = frame.cellRight(OpencodeSplash.BORDER_LAST_COLUMN)
    assertTrue(
      "row ${OpencodeSplash.BORDER_ROW} draws ink up to x=${ink.last}, past its last cell's right edge " +
        "at $lastCellEnd - the border runs on past the box",
      ink.last <= lastCellEnd + CELL_EDGE_PROBE - 1,
    )
  }

  /**
   * Ordinary text is drawn exactly where it was: the footer is monospace, its advance agrees with
   * the cell, and the rule must leave it alone - the footer's own first and last letters stay in
   * their columns.
   */
  @Test
  fun ordinaryTextKeepsTheCellPitch() {
    val frame = captureSplash()
    val first = frame.cellLeft(OpencodeSplash.FOOTER_FIRST_COLUMN)
    val last = frame.cellRight(OpencodeSplash.FOOTER_LAST_COLUMN)
    val ink = checkNotNull(frame.inkSpan(OpencodeSplash.FOOTER_ROW, first - CELL_EDGE_PROBE, last)) {
      "the footer draws no ink between $first and $last"
    }
    assertTrue("the footer's ink starts at ${ink.first}, not at its first cell's edge $first", ink.first >= first - 1)
    assertTrue("the footer's ink ends at ${ink.last}, not at its last cell's edge $last", ink.last <= last - 1)
  }

  private fun captureSplash(): SplashFrame {
    val emulator: TerminalEmulator = OpencodeSplash.replay()
    var cell: Size? = null
    compose.setThemedContent {
      TerminalCanvas(
        emulator,
        onGridSizeChanged = { _, measured -> cell = measured },
        modifier = Modifier.fillMaxSize(),
      )
    }
    compose.waitForIdle()
    val root = compose.onRoot()
    val image = root.captureToImage()
    return SplashFrame(image, requireNotNull(cell) { "onGridSizeChanged was never called" })
  }

  private companion object {
    /** Wide enough to hold a block glyph's left bearing, narrow enough that a glyph off by 12 px misses it. */
    const val CELL_EDGE_PROBE = 3

    /** The blank cell between the logo's first letter (`█▀▀█`, columns 18-21) and its second (from 23). */
    const val LETTER_GAP_COLUMN = 22
  }
}

/**
 * One captured splash: the grid it was drawn at, and the pixels of the frame.
 *
 * A cell's ink is read as a horizontal span inside one row's band, because which vertical part of a
 * cell a block fills is the glyph's business - `▀` paints its top half, `█` all of it - and the
 * assertion is about the columns, not about the glyph's height.
 */
private class SplashFrame(private val image: ImageBitmap, cell: Size) {
  private val pixels = image.toPixelMap()
  private val bandHeight = cell.height
  private val pitch = cell.width

  val imageWidth: Int get() = image.width

  /** The first pixel column of [column]'s cell. */
  fun cellLeft(column: Int): Int = (column * pitch).toInt()

  /** The first pixel column past [column]'s cell. */
  fun cellRight(column: Int): Int = ((column + 1) * pitch).toInt()

  /** The x range carrying ink between [fromX] and [toX] within [row]'s band, or `null` for none. */
  fun inkSpan(row: Int, fromX: Int, toX: Int): IntRange? {
    val bandTop = (row * bandHeight).toInt()
    val top = bandTop.coerceAtLeast(0)
    val bottom = minOf((bandTop + bandHeight).toInt(), image.height)
    val firstX = fromX.coerceAtLeast(0)
    val lastX = toX.coerceAtMost(image.width)
    val inked = (firstX until lastX).filter { x -> anyInk(x, top, bottom) }
    if (inked.isEmpty()) return null
    return inked.first()..inked.last()
  }

  private fun anyInk(x: Int, top: Int, bottom: Int): Boolean = (top until bottom).any { y -> isInk(x, y) }

  /** A pixel carries ink when any channel stands above the terminal's own background. */
  private fun isInk(x: Int, y: Int): Boolean {
    val pixel = pixels[x, y]
    return maxOf(pixel.red, pixel.green, pixel.blue) > INK_LEVEL
  }

  private companion object {
    /** Below the dimmest glyph the frame draws (a 256-colour grey), far above its background. */
    const val INK_LEVEL = 0.08f
  }
}
