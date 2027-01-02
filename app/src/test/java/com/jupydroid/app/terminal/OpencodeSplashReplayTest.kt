package com.jupydroid.app.terminal

import com.jupydroid.app.ui.terminal.textOfRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * opencode 1.19.3's own frame, replayed through [TerminalEmulator] at the grid it was recorded at.
 *
 * The stream is `scripts/testdata/opencode-1.19.3/stream.bin` - every byte opencode wrote into a
 * Space's terminal on the tablet, taken by `scripts/opencode-draws-whole-cells-driver.sh` and
 * pinned as a fixture (ADR-0132). What these tests hold is the *model's* half of the reported frame:
 * that opencode's cells survive the parser, block drawing, the box's border and the footer's
 * `ctrl+p commands` alike. What the drawn cells look like is `TerminalCanvasTest`'s.
 *
 * The rows are the frame the report was taken on, so a change that loses a cell fails here rather
 * than only on a device - which is the one thing a screenshot cannot do at commit time.
 */
class OpencodeSplashReplayTest {
  /**
   * The grid comes from the fixture's own `size.txt`, and nowhere else: the splash opencode drew at
   * 74 columns is not the splash it would have drawn at 40, so a replay at another size tests a
   * frame nobody ever saw.
   */
  @Test
  fun `the stream replays at the grid it was recorded at`() {
    val size = recordedSize()
    assertEquals(74, size.columns)
    assertEquals(25, size.rows)
    val screen = replay(size).screen
    assertEquals(25, screen.rows)
  }

  /** `█▀▀█ █▀▀█ …` - the logo is block art, and the parser keeps every block cell in its column. */
  @Test
  fun `the logo replays as the block cells opencode wrote`() {
    val emulator = replay()
    assertEquals(" ".repeat(51) + "▄", rowText(emulator, LOGO_DOT_ROW))
    assertEquals(" ".repeat(18) + "█▀▀█ █▀▀█ █▀▀█ █▀▀▄ █▀▀▀ █▀▀█ █▀▀█ █▀▀█", rowText(emulator, LOGO_TOP_ROW))
    assertEquals(" ".repeat(18) + "█  █ █  █ █▀▀▀ █  █ █    █  █ █  █ █▀▀▀", rowText(emulator, LOGO_TOP_ROW + 1))
    // The bottom row arrives as four writes at explicit columns - the last two blocks have their own
    // colour - and its one blank column, between the fourth block and the fifth, is opencode's own.
    assertEquals(" ".repeat(18) + "▀▀▀▀ █▀▀▀ ▀▀▀▀ ▀▀▀▀ ▀▀▀▀ ▀▀▀▀ ▀▀▀▀ ▀▀▀▀", rowText(emulator, LOGO_TOP_ROW + 2))
  }

  /**
   * The prompt box's bottom border is one `▀` per column, from the second one to the column before
   * the edge - the row the report shows as a dashed line, because each of those cells is drawn at the
   * fallback font's wider advance. The model is whole; the drawing is `TerminalCanvasTest`'s.
   */
  @Test
  fun `the prompt box border is one cell per column`() {
    assertEquals("  ╹" + "▀".repeat(69), rowText(replay(), BORDER_ROW))
  }

  /** The box's own rows, left edge included: `┃` is a cell like any other, and its prompt survives. */
  @Test
  fun `the prompt box keeps its edge and its text`() {
    val emulator = replay()
    assertEquals("  ┃", rowText(emulator, PROMPT_ROW - 1))
    assertEquals("  ┃  Ask anything… \"Fix a TODO in the codebase\"", rowText(emulator, PROMPT_ROW))
    assertEquals("  ┃  Build · Big Pickle OpenCode", rowText(emulator, MODEL_ROW))
  }

  /**
   * `tab agents  ctrl+p commands`, ending two columns short of the grid's right edge.
   *
   * opencode writes it as four runs at explicit columns - `tab `, `agents`, `ctrl+p `, `commands` -
   * so this also pins that the parser keeps each run where it was written. The report's clipped
   * `rl+p` was the program's own diff against a screen it thought it knew: this fixture shows the
   * model holding all thirteen glyphs, and that is what a regression would have to break.
   */
  @Test
  fun `the footer keeps every keybinding opencode wrote`() {
    val footer = rowText(replay(), FOOTER_ROW)
    assertEquals(" ".repeat(45) + "tab agents  ctrl+p commands", footer)
    assertTrue("the footer reads ctrl+p, not rl+p", footer.endsWith("ctrl+p commands"))
  }

  /** The tip and the version are ordinary text runs, and a block-drawing row next to them changes neither. */
  @Test
  fun `the tip and the version replay as written`() {
    val emulator = replay()
    assertEquals(
      " ".repeat(9) + "● Tip Run /connect to add an AI provider and start coding",
      rowText(emulator, TIP_ROW),
    )
    assertEquals("  ~" + " ".repeat(63) + "1.19.3", rowText(emulator, VERSION_ROW))
  }

  /** No row of the frame holds more cells than the grid has columns. */
  @Test
  fun `no row is wider than the grid`() {
    val screen = replay().screen
    val grid = screen.grid
    for (row in 0 until screen.rows) {
      val line = grid.rowAt(row)
      assertTrue("row $row is ${line.spaceUsed} columns wide", line.spaceUsed <= screen.columns)
    }
  }
}

/** The grid the fixture's own `size.txt` states, parsed the way the recorder wrote it. */
private fun recordedSize(): RecordedSize {
  val state = fixture("size.txt")
  val decoded = state.decodeToString()
  val text = decoded.trim()
  val fields = text.split(' ')
  val parts = fields.associate { field ->
    val (name, value) = field.split('=', limit = 2)
    name to value
  }
  return RecordedSize(
    columns = requireNotNull(parts["columns"]?.toIntOrNull()) { "size.txt names no columns: '$text'" },
    rows = requireNotNull(parts["rows"]?.toIntOrNull()) { "size.txt names no rows: '$text'" },
  )
}

private data class RecordedSize(val columns: Int, val rows: Int)

/** The fixture as the test classpath sees it - the test source set reads `scripts/testdata/` as a resource root. */
private fun fixture(name: String): ByteArray {
  val type = OpencodeSplashReplayTest::class.java
  val stream = checkNotNull(type.getResourceAsStream("/opencode-1.19.3/$name")) {
    "/opencode-1.19.3/$name is not on the test classpath"
  }
  return stream.use { it.readBytes() }
}

private fun replay(size: RecordedSize = recordedSize()): TerminalEmulator {
  val emulator = TerminalEmulator(TerminalDimensions(size.columns, size.rows), RecordingNotices(), RecordingReplies())
  val stream = fixture("stream.bin")
  emulator.append(stream, stream.size)
  return emulator
}

/** The row's text as the semantics layer and a screen reader read it: trailing blanks off. */
private fun rowText(emulator: TerminalEmulator, row: Int): String {
  val screen = emulator.screen
  val grid = screen.grid
  val line = grid.rowAt(row)
  return textOfRow(line)
}

private const val LOGO_DOT_ROW = 5
private const val LOGO_TOP_ROW = 6
private const val BORDER_ROW = 16
private const val PROMPT_ROW = 13
private const val MODEL_ROW = 15
private const val FOOTER_ROW = 17
private const val TIP_ROW = 21
private const val VERSION_ROW = 23
