package com.jupydroid.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import com.jupydroid.app.terminal.TerminalEmulator
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.app.ui.terminal.TerminalCanvas

/** A terminal frame drawn by [TerminalCanvas], read by cell and by pixel. */
internal class DrawnFrame(private val pixels: PixelMap, cell: Size) {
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
     * Above the seam's greys (`#262626`–`#444444`, 0.15–0.27) and below the dimmest block ink the
     * committed splash draws: the logo's own grey is `#7f7f7f`, 0.498, which a 0.5 threshold would
     * call a hole.
     */
    const val INK_LEVEL = 0.35f
  }
}

/**
 * Draws [emulator]'s grid through [TerminalCanvas] and reads the frame back.
 *
 * A cell's pitch is 14.81 px on `SM-X216B`, not a whole one: a cell's edges are read at the drawn
 * pitch and rounded, the way `TerminalCanvas` places every run, so the window this samples is the
 * window the canvas drew.
 */
internal fun ComposeContentTestRule.captureTerminal(emulator: TerminalEmulator): DrawnFrame {
  var cell: Size? = null
  setThemedContent {
    TerminalCanvas(
      emulator = emulator,
      onGridSizeChanged = { _, measured -> cell = measured },
      modifier = Modifier.fillMaxSize(),
    )
  }
  waitForIdle()
  val shot = onRoot().captureToImage()
  val pixels = shot.toPixelMap()
  return DrawnFrame(pixels, requireNotNull(cell) { "onGridSizeChanged was never called" })
}
