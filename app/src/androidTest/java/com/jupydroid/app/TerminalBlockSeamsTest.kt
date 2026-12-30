package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a person sees of opencode's splash where its block art joins: no seam between one block row
 * and the row beneath it. The seam between two *adjacent* block cells is reported by
 * `scripts/read_terminal_block_seams.py` on the device's own frame instead, because a test that
 * sampled the splash's junctions passed on the parent build too - the parent draws a whole run as
 * text and the fallback's glyphs inside one run already touch - so it would have been a test that
 * could not fail (ADR-0228).
 *
 * The block glyphs come from a fallback font whose ink is 1.213 em tall inside the row's 1.3077 em
 * and 8 % narrower than its own advance, so drawn from the font they leave a **2 px** band between
 * stacked rows and a dim **~1 px** column between adjacent blocks (ADR-0219 recorded both). These
 * read the committed frame ([OpencodeSplash]) at the columns the logo actually inks, so a rule that
 * closes one seam and opens another fails here.
 *
 * Proven red first on `SM-X216B`, the device whose fallback font draws these glyphs.
 */
@RunWith(AndroidJUnit4::class)
class TerminalBlockSeamsTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  /**
   * The logo's first column is a full block on each of its three rows - `█` on the top two and `▀`
   * on the bottom - so a vertical scan there crosses both row boundaries through ink.
   */
  @Test
  fun theLogosStackedBlockRowsMeetAtTheirBoundaries() {
    val splash = compose.captureTerminal(OpencodeSplash.replay())
    for (boundary in intArrayOf(OpencodeSplash.LOGO_ROW + 1, OpencodeSplash.LOGO_ROW + 2)) {
      val boundaryTop = splash.cellTop(boundary)
      val stemColumn = splash.cellCentre(STEM_COLUMN)
      val seam = splash.backgroundScanline(stemColumn, boundaryTop - SEAM_PROBE, boundaryTop + SEAM_PROBE)
      assertNull(
        "the boundary at row $boundary's top carries a background scanline at y=$seam: the row above ends " +
          "before the row below begins",
        seam,
      )
    }
  }

  /**
   * A full block is the whole cell: its first and last scanlines carry ink, which is what makes the
   * row above it able to meet it at all.
   */
  @Test
  fun aFullBlockReachesBothEdgesOfItsCell() {
    val splash = compose.captureTerminal(OpencodeSplash.replay())
    val top = splash.cellTop(OpencodeSplash.LOGO_ROW)
    val bottom = splash.cellBottom(OpencodeSplash.LOGO_ROW)
    val column = splash.cellCentre(STEM_COLUMN)
    for (y in intArrayOf(top, bottom)) {
      assertTrue(
        "the full block at column $STEM_COLUMN leaves y=$y of its cell ($top..$bottom) to the background",
        splash.isInk(column, y),
      )
    }
  }

  /**
   * The logo's top bar joins `█` to `▀` at columns start+1 and start+3 of each letter. Fractional
   * rectangles left a dim column at each junction - a phone's 23.26 px cell made it visible as a
   * vertical line through the letters - while whole-pixel cell boxes make the two shapes meet on
   * one column. The first four letters are the muted half of the logo, whose ink is dim enough
   * that the composite fell below the frame's ink floor.
   */
  @Test
  fun theLogosTopBarCarriesNoDimColumnBetweenItsShapes() {
    val splash = compose.captureTerminal(OpencodeSplash.replay())
    val top = splash.cellTop(OpencodeSplash.LOGO_ROW) + BAR_PROBE
    val bottom = splash.cellTop(OpencodeSplash.LOGO_ROW) + (splash.rowHeight / 2).toInt() - BAR_PROBE
    for (start in OpencodeSplash.LETTER_COLUMNS.take(MUTED_LETTERS)) {
      for (column in intArrayOf(start + 1, start + 3)) {
        val seam = splash.backgroundScanline(splash.cellLeft(column), top, bottom)
        assertNull(
          "letter at column $start has a dim scanline at y=$seam in column $column's boundary pixel " +
            "x=${splash.cellLeft(column)}",
          seam,
        )
      }
    }
  }

  private companion object {
    /** The logo's first column, a full block on all three of its rows. */
    const val STEM_COLUMN = 18

    /** How many logo letters use the muted colour, dim enough to read a fractional seam as a hole. */
    const val MUTED_LETTERS = 4

    /** Scanlines inside the top half of the bar, clear of its antialiased top edge. */
    const val BAR_PROBE = 2

    /** Scanlines read on each side of a row boundary: the seam is 2 px, and this outlasts a rounding. */
    const val SEAM_PROBE = 2
  }
}
