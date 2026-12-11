package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.app.ui.terminal.TerminalCanvas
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
 * A pixel is ink at [INK_LEVEL]: above the seam's own dim greys (`#262626`–`#444444`, 0.15–0.27) and
 * below the dimmest ink this frame draws (`#7f7f7f`, 0.498 - the logo's own grey), because the seam
 * must read as a hole and the glyph must not.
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
    val splash = captureSplash()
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
    val splash = captureSplash()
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

  private fun captureSplash(): SplashPixels {
    var cell: Size? = null
    compose.setThemedContent {
      TerminalCanvas(
        emulator = OpencodeSplash.replay(),
        onGridSizeChanged = { _, measured -> cell = measured },
        modifier = Modifier.fillMaxSize(),
      )
    }
    compose.waitForIdle()
    val root = compose.onRoot()
    val shot = root.captureToImage()
    val measured = requireNotNull(cell) { "onGridSizeChanged was never called" }
    return SplashPixels(shot.toPixelMap(), measured)
  }

  private companion object {
    /** The logo's first column, a full block on all three of its rows. */
    const val STEM_COLUMN = 18

    /** Scanlines read on each side of a row boundary: the seam is 2 px, and this outlasts a rounding. */
    const val SEAM_PROBE = 2
  }
}

/**
 * One captured splash, read by cell and by pixel.
 *
 * A cell's pitch is 14.81 px on `SM-X216B`, not a whole one: a cell's edges are read at the drawn
 * pitch and rounded, the way `TerminalCanvas` places every run, so the window this samples is the
 * window the canvas drew.
 */
private class SplashPixels(private val pixels: PixelMap, cell: Size) {
  private val pitch: Float = cell.width

  /** A row's own height in pixels, at the drawn pitch like the cell width. */
  val rowHeight: Float = cell.height

  fun cellLeft(column: Int): Int = (column * pitch).toInt()

  /** The pixel column in the middle of [column]'s cell, where a glyph's own ink has to be. */
  fun cellCentre(column: Int): Int = cellLeft(column) + (pitch / 2).toInt()

  /** The first scanline of [row]'s band. */
  fun cellTop(row: Int): Int = (row * rowHeight).toInt()

  /** The last scanline of [row]'s band. */
  fun cellBottom(row: Int): Int = ((row + 1) * rowHeight).toInt() - 1

  fun isInk(x: Int, y: Int): Boolean {
    val pixel: Color = pixels[x, y]
    return maxOf(pixel.red, pixel.green, pixel.blue) > INK_LEVEL
  }

  /** The first background scanline at [x] between [fromY] and [toY], or `null` when all of them carry ink. */
  fun backgroundScanline(x: Int, fromY: Int, toY: Int): Int? = (fromY..toY).firstOrNull { y -> !isInk(x, y) }

  private companion object {
    /**
     * Above the seam's greys (`#262626`–`#444444`, 0.15–0.27) and below the dimmest block ink this
     * frame draws: the logo's own grey is `#7f7f7f`, 0.498, which a 0.5 threshold would call a hole.
     */
    const val INK_LEVEL = 0.35f
  }
}
