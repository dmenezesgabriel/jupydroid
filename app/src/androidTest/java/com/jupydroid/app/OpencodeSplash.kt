package com.jupydroid.app

import com.jupydroid.app.terminal.TerminalDimensions
import com.jupydroid.app.terminal.TerminalEmulator
import com.jupydroid.app.terminal.TerminalNotices
import com.jupydroid.app.terminal.TerminalReplies

/**
 * opencode 1.19.3's own splash, replayed at the grid it was recorded at - the frame
 * `docs/architecture.md` §11's `GAP-245` was reported from, so a drawing test can assert on the
 * screen that broke rather than on a shape a test invented.
 *
 * The bytes are `scripts/testdata/opencode-1.19.3/stream.bin`, taken from a Space's terminal on
 * `SM-X216B` by `scripts/opencode-draws-whole-cells-driver.sh` and committed as a fixture
 * (ADR-0132). Both test source sets read that tree as a resource root (`app/build.gradle.kts`), so
 * the JVM replay of the model and this drawing half read one copy. The rows and columns below are
 * the ones `scripts/testdata/opencode-1.19.3/size.txt` records and `OpencodeSplashReplayTest`
 * pins; a drawing test that guessed another grid would be drawing a frame nobody saw.
 *
 * ```
 * val emulator = OpencodeSplash.replay()
 * ```
 */
internal object OpencodeSplash {
  /** The pty's own size when the frame was written: 74 columns by 25 rows. */
  const val COLUMNS = 74
  const val ROWS = 25

  /** The logo's first row of block letters, `█▀▀█ █▀▀█ …` from column 18. */
  const val LOGO_ROW = 6

  /** The prompt box's bottom border: one `▀` per column, from column 3 to column 71. */
  const val BORDER_ROW = 16

  /** The columns that border's cells occupy: `  ╹` then 69 `▀`, so column 72 is blank. */
  const val BORDER_FIRST_COLUMN = 3
  const val BORDER_LAST_COLUMN = 71

  /** The footer's `tab agents  ctrl+p commands`, from column 45 - ordinary monospace text. */
  const val FOOTER_ROW = 17

  /**
   * Where each letter of [LOGO_ROW] starts. Each is preceded by the letter gap's own blank cell, so
   * the only ink that can reach its first pixels is the glyph's own - which is what a run drawn at
   * the wrong pitch takes away.
   */
  val LETTER_COLUMNS = intArrayOf(18, 23, 28, 33, 38, 43, 48, 53)

  /** The footer's own columns: `t` at 45 through the last `s` at 67. */
  const val FOOTER_FIRST_COLUMN = 45
  const val FOOTER_LAST_COLUMN = 67

  fun replay(): TerminalEmulator {
    val emulator = TerminalEmulator(TerminalDimensions(COLUMNS, ROWS), SilentNotices(), SilentReplies())
    val stream = stream()
    emulator.append(stream, stream.size)
    return emulator
  }

  private fun stream(): ByteArray {
    val type = OpencodeSplash::class.java
    val resource = checkNotNull(type.getResourceAsStream("/opencode-1.19.3/stream.bin")) {
      "/opencode-1.19.3/stream.bin is not on the instrumentation classpath: " +
        "app/build.gradle.kts names scripts/testdata/ as an androidTest resource root"
    }
    return resource.use { it.readBytes() }
  }
}

private class SilentNotices : TerminalNotices {
  override fun onBell() = Unit
  override fun onTitleChanged(oldTitle: String?, newTitle: String?) = Unit
  override fun onColorsChanged() = Unit
  override fun onClipboardCopy(text: String) = Unit
}

private class SilentReplies : TerminalReplies {
  override fun reply(text: String) = Unit
}
