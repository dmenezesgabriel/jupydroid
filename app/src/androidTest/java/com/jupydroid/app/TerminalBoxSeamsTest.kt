package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.terminal.TerminalDimensions
import com.jupydroid.app.terminal.TerminalEmulator
import com.jupydroid.app.terminal.TerminalNotices
import com.jupydroid.app.terminal.TerminalPalette
import com.jupydroid.app.terminal.TerminalReplies
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a person sees of box drawing where its ink must join: the prompt box's left edge is one line
 * from the box's first row to the border row it stands on, and a rounded corner's arms reach the
 * cell's own edges, which is what makes a corner join the lines either side of it.
 *
 * Drawn from the font these leave the row's 2 px seam at every boundary, exactly as the blocks did
 * (`TerminalBlockSeamsTest`): the fallback's ink is 1.213 em inside the row's 1.3077 em and inset
 * from its advance, so a `┃` column steps at each row and a corner's arm stops short of its cell.
 *
 * Proven red first on `SM-X216B`, the device whose fallback font draws these glyphs.
 */
@RunWith(AndroidJUnit4::class)
class TerminalBoxSeamsTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  /**
   * The splash's prompt box is a `┃` on rows 12–15 and a `╹` at the border row, so a vertical scan
   * down its column crosses four row boundaries and the corner into the border.
   */
  @Test
  fun thePromptBoxsLeftEdgeIsOneLine() {
    val splash = compose.captureTerminal(OpencodeSplash.replay())
    val column = splash.cellCentre(BOX_EDGE_COLUMN)
    val top = splash.cellTop(BOX_FIRST_ROW)
    // The border row is a `╹`: its ink covers the top half of its cell, so the scan ends just inside
    // that half. Reading on into it would sample the stub's own end, which no join closes.
    val bottom = splash.cellTop(OpencodeSplash.BORDER_ROW) + 1
    val seam = splash.backgroundScanline(column, top, bottom)
    assertNull(
      "the prompt box's left edge carries a background scanline at y=$seam between rows " +
        "$BOX_FIRST_ROW and ${OpencodeSplash.BORDER_ROW}",
      seam,
    )
  }

  /**
   * A `╭`'s vertical arm reaches its cell's last scanline and must meet the `│` below it: the join
   * is the row boundary, where the font's ink starts a pixel or two inside the cell. The scan runs
   * from the corner's last scanline to the opposite corner's first, so it crosses that boundary and
   * the one above it.
   */
  @Test
  fun aRoundedCornersArmMeetsTheLineBelowIt() {
    val frame = compose.captureTerminal(roundedBoxEmulator())
    val column = frame.cellCentre(CORNER_COLUMN)
    val seam = frame.backgroundScanline(column, frame.cellBottom(CORNER_ROW), frame.cellTop(LAST_ROW))
    assertNull(
      "the rounded box's left edge carries a background scanline at y=$seam between rows $CORNER_ROW and $LAST_ROW",
      seam,
    )
  }

  /** A three-row rounded box: the corner under test, its two straight edges, and the opposite corner. */
  private fun roundedBoxEmulator(): TerminalEmulator {
    val emulator = TerminalEmulator(
      TerminalDimensions(columns = 5, rows = 3),
      notices = object : TerminalNotices {
        override fun onBell() = Unit
        override fun onTitleChanged(oldTitle: String?, newTitle: String?) = Unit
        override fun onColorsChanged() = Unit
        override fun onClipboardCopy(text: String) = Unit
      },
      replies = object : TerminalReplies {
        override fun reply(text: String) = Unit
      },
      palette = TerminalPalette.REFERENCE,
    )
    val stream = "╭──╮\r\n│  │\r\n╰──╯".toByteArray()
    emulator.append(stream, stream.size)
    return emulator
  }

  private companion object {
    /** The prompt box's left edge column in the committed splash. */
    const val BOX_EDGE_COLUMN = 2

    /** The box's first `┃` row; its border row is `OpencodeSplash.BORDER_ROW`. */
    const val BOX_FIRST_ROW = 12

    const val CORNER_COLUMN = 0
    const val CORNER_ROW = 0
    const val LAST_ROW = 2
  }
}
