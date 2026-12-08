package com.jupydroid.app.terminal

import com.jupydroid.app.property.PropertyRuns
import com.jupydroid.app.property.StatefulRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.ImperativeCommand
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The terminal grid over the class of writes, scrolls and column resizes a shell produces, rather
 * than the one example each repair arrived with (ADR-0211).
 *
 * **Writes have an oracle written here**, not read back from the row: a plain column-indexed array
 * whose entry at column `c` holds the code points written at that column, rebuilt into the row's
 * own char sequence on demand. A wide character covers two columns, a combining mark joins the cell
 * before it, and a write on a wide character's second half blanks both halves - the rules
 * `TerminalRowTest` states one example at a time, applied to whatever the generator writes. Nothing
 * here reads `RowText`'s packed array or a private field: the row's own surface (`text`,
 * `spaceUsed`, `findStartOfColumn`, `isBlank`) is what a renderer and a selection consume.
 *
 * **A scroll is the same model** over the screen and a transcript bounded the way `RowRing` bounds
 * it: the row at the top of the region is filed as the newest history row and the revealed one
 * blanked, while the rows outside the region stay where they are (termux-app@3df69d1d,
 * `TerminalBuffer.scrollDownOneLine`).
 *
 * **The reflow is a separate question**, asked of the real emulator so the wrap flags are the
 * parser's rather than a test's: the glyphs the screen prints survive in the order they were
 * printed, and the cursor the resize reports is inside the new screen. Blanks are layout here - a
 * re-wrapped row keeps a blank where a wide character did not fit and drops one at the end of a
 * row - so the exact rows are `ResizeTest.aColumnResizeReflowsWrappedRowsAndTheCursorFollowsItsCharacter`'s
 * job. The generated text ends at a line boundary on purpose: `GridReflow` replays a row only up to
 * the cursor, and a combining mark shares its base's column, so a mark left as the last thing
 * printed would be the cursor's own tail and dropped.
 */
class TerminalGridPropertyTest {
  @Test
  fun writesLeaveEveryRowEqualToAPlainColumnModel() {
    SHAPES.forEach { shape ->
      StatefulRuns.scenarios {
        val world = GridWorld(shape, WRITE_KINDS)
        world.scenario()
      }
    }
  }

  @Test
  fun writesAndScrollsLeaveEveryRowAndTheTranscriptEqualToAPlainColumnModel() {
    SHAPES.forEach { shape ->
      StatefulRuns.scenarios {
        val world = GridWorld(shape, SCROLL_KINDS)
        world.scenario()
      }
    }
  }

  @Test
  fun aResizeKeepsThePrintedGlyphsAndPutsTheCursorInBounds() {
    PropertyRuns.forAll(reflowInputs()) { input -> assertReflowed(input) }
  }
}

/**
 * A grid's shape: how wide, how many rows are the screen, and how deep the ring is - its transcript
 * being `totalRows - screenRows` rows deep.
 */
private data class GridShape(val columns: Int, val screenRows: Int, val totalRows: Int)

/** One thing that can happen to the grid, one at a time. */
private enum class CommandKind { WRITE, STACK, SCROLL }

/**
 * The grid, the model, and the assertion between them after every command.
 *
 * Every step ends in [assertAgrees], so the whole run is checked rather than its last step - that is
 * what lets a shrunk command sequence name the write or the scroll that broke a row.
 *
 * [stack] exists to aim the generator at the one-column cap (`MAX_COMBINING_CHARACTERS_PER_COLUMN`):
 * a uniform draw would write sixteen marks onto one column once in a very long run, so the count is
 * the generator's own value, the way `IdleServerStopperPropertyTest` aims its advance at the grace.
 */
private class GridWorld(private val shape: GridShape, private val kinds: List<CommandKind>) {
  private val grid = TerminalGrid(shape.columns, shape.totalRows, shape.screenRows)
  private val model = GridModel(shape)
  private var lastRow = 0
  private var lastColumn = 0

  fun scenario(): ImperativeCommand = ImperativeCommand { environment -> run(environment) }

  private fun run(environment: ImperativeCommand.Environment) {
    environment.executeCommands(IntDistribution.uniform(0, COMMANDS), commands())
  }

  private fun commands(): Generator<ImperativeCommand> = Generator.anyOf(kinds.map { kind -> commandOf(kind) })

  private fun commandOf(kind: CommandKind): Generator<ImperativeCommand> = when (kind) {
    CommandKind.WRITE -> writing()
    CommandKind.STACK -> stacking()
    CommandKind.SCROLL -> scrolling()
  }

  private fun writing(): Generator<ImperativeCommand> {
    val placed = Generator.zipWith(rowIndexes(), Generator.integers(0, shape.columns - 1)) { row, column ->
      row to column
    }
    return Generator.zipWith(placed, generatorsOfCodePoints()) { (row, column), codePoint ->
      ImperativeCommand { write(row, column, codePoint) }
    }
  }

  private fun stacking(): Generator<ImperativeCommand> =
    Generator.integers(0, MOST_MARKS_STACKED).map { count -> ImperativeCommand { stack(count) } }

  private fun scrolling(): Generator<ImperativeCommand> {
    val margins = Generator.zipWith(rowIndexes(), Generator.integers(0, shape.screenRows - 1)) { top, extra ->
      top to (top + 1 + extra).coerceAtMost(shape.screenRows)
    }
    return margins.map { (top, bottom) -> ImperativeCommand { scroll(top, bottom) } }
  }

  private fun rowIndexes(): Generator<Int> = Generator.integers(0, shape.screenRows - 1)

  private fun write(row: Int, column: Int, codePoint: Int) {
    val target = column.coerceAtMost(lastWritableColumn(codePoint))
    grid.setChar(target, row, codePoint, CellStyle.NORMAL)
    model.write(row, target, codePoint)
    lastRow = row
    lastColumn = target
    assertAgrees("a write of $codePoint at row $row column $target")
  }

  /** A wide character in the last column is refused, and the parser wraps before it can ask. */
  private fun lastWritableColumn(codePoint: Int): Int = (shape.columns - 1).takeIf {
    CharacterWidth.of(codePoint) != WIDE
  } ?: (shape.columns - 2)

  private fun stack(count: Int) {
    repeat(count) { placeMark() }
    assertAgrees("$count marks stacked at row $lastRow column $lastColumn")
  }

  private fun placeMark() {
    grid.setChar(lastColumn, lastRow, MARK, CellStyle.NORMAL)
    model.write(lastRow, lastColumn, MARK)
  }

  private fun scroll(top: Int, bottom: Int) {
    grid.scrollDownOneLine(top, bottom, CellStyle.NORMAL)
    model.scroll(top, bottom)
    assertAgrees("a scroll of rows $top until $bottom")
  }

  private fun assertAgrees(what: String) {
    val liveRows = grid.activeTranscriptRows
    assertEquals("$what: the transcript", model.transcriptSize, liveRows)
    for (row in -liveRows until shape.screenRows) assertRowAgrees(what, row)
  }

  private fun assertRowAgrees(what: String, row: Int) {
    val expectedRow = model.rowAt(row)
    val line = grid.rowAt(row)
    val expected = expectedRow.text()
    assertEquals("$what: row $row text", expected, textOf(line))
    assertEquals("$what: row $row chars used", expected.length, line.spaceUsed)
    assertEquals("$what: row $row blank", expectedRow.isBlank(), line.isBlank())
    for (column in 0..shape.columns) {
      assertEquals("$what: row $row column $column", expectedRow.startOf(column), line.findStartOfColumn(column))
    }
  }
}

/** The screen and its transcript as plain rows, bounded the way the ring bounds the transcript. */
private class GridModel(private val shape: GridShape) {
  private val screen = MutableList(shape.screenRows) { ModelRow(shape.columns) }
  private val transcript = ArrayDeque<ModelRow>()

  val transcriptSize: Int get() = transcript.size

  fun rowAt(externalRow: Int): ModelRow {
    if (externalRow >= 0) return screen[externalRow]
    return transcript[transcript.size + externalRow]
  }

  fun write(row: Int, column: Int, codePoint: Int) {
    screen[row].write(column, codePoint)
  }

  /**
   * `RowRing.scrollDownOneLine`: the row at the top of the region becomes the newest transcript row,
   * the region's rows shift up one, and the one it reveals is blanked. A transcript already at the
   * ring's depth drops its oldest row, which is what a full ring does.
   */
  fun scroll(top: Int, bottom: Int) {
    fileAsTranscript(screen[top])
    for (row in top until bottom - 1) screen[row] = screen[row + 1]
    screen[bottom - 1] = ModelRow(shape.columns)
  }

  private fun fileAsTranscript(row: ModelRow) {
    if (depth() == 0) return
    transcript.addLast(row)
    if (transcript.size > depth()) transcript.removeFirst()
  }

  private fun depth(): Int = shape.totalRows - shape.screenRows
}

/**
 * One row as a plain column-indexed array: entry `c` is the cell that **starts** at column `c`, or
 * `null` when `c` is the second half of the wide character that starts at `c - 1`. A cell's code
 * points are its base first and the combining marks written over it after.
 */
private class ModelRow(private val columns: Int) {
  private val cells = arrayOfNulls<MutableList<Int>>(columns)

  init {
    for (column in 0 until columns) cells[column] = mutableListOf(' '.code)
  }

  fun write(column: Int, codePoint: Int) {
    val width = CharacterWidth.of(codePoint)
    if (width <= 0) {
      combine(column, codePoint)
      return
    }
    blankTheHalfAt(column)
    blankTheWideAfter(column, width)
    replace(column, codePoint, width)
  }

  fun text(): String {
    val text = StringBuilder()
    for (cell in cells) {
      if (cell == null) continue
      for (codePoint in cell) text.append(glyphOf(codePoint))
    }
    return text.toString()
  }

  /**
   * The char index where [column] begins: the cell's own start, or the start of the wide character
   * that straddles it when [column] is that character's second half.
   */
  fun startOf(column: Int): Int {
    var start = 0
    var current = 0
    while (current < column) {
      val cell = requireNotNull(cells[current]) { "column $current starts no cell in a row of $columns" }
      val width = widthOf(cell)
      if (current + width > column) return start
      start += charsOf(cell)
      current += width
    }
    return start
  }

  fun isBlank(): Boolean = text().all { it == ' ' }

  /** A mark belongs to the cell the cursor already moved past - the wide half's cell if it hit one. */
  private fun combine(column: Int, codePoint: Int) {
    val target = column.takeIf { cells[it] != null } ?: (column - 1)
    val cell = cells[target]
    if (cell == null) return
    if (zeroWidthCount(cell) >= TerminalRow.MAX_COMBINING_CHARACTERS_PER_COLUMN) return
    cell.add(codePoint)
  }

  /** Writing over either half of a wide character gives both halves back as spaces. */
  private fun blankTheHalfAt(column: Int) {
    if (column <= 0 || cells[column] != null) return
    cells[column - 1] = mutableListOf(' '.code)
    cells[column] = mutableListOf(' '.code)
  }

  private fun blankTheWideAfter(column: Int, width: Int) {
    if (width != WIDE || column + 1 >= columns) return
    val following = cells[column + 1]
    if (following == null || widthOf(following) != WIDE) return
    cells[column + 1] = mutableListOf(' '.code)
    cells[column + 2] = mutableListOf(' '.code)
  }

  /**
   * The cell at [column] takes [codePoint]. A narrow cell a wide character swallows contributes its
   * combining marks to the wide one, since they sit after the new base in the row's char array; a
   * wide character in the row's second to last column ends the row instead, so nothing after it is
   * kept.
   */
  private fun replace(column: Int, codePoint: Int, width: Int) {
    val previous = requireNotNull(cells[column]) { "column $column has no cell in a row of $columns" }
    val previousWidth = widthOf(previous)
    if (width == WIDE) {
      cells[column] = mutableListOf(codePoint).apply { addAll(swallowedMarks(column)) }
      if (column + 1 < columns) cells[column + 1] = null
      return
    }
    cells[column] = mutableListOf(codePoint)
    if (previousWidth == WIDE) cells[column + 1] = mutableListOf(' '.code)
  }

  /** The marks of the narrow cell a wide character swallows, unless the row ends after [column]. */
  private fun swallowedMarks(column: Int): List<Int> {
    if (column == columns - 2) return emptyList()
    return marksOf(cells.getOrNull(column + 1))
  }

  private fun marksOf(cell: MutableList<Int>?): List<Int> {
    if (cell == null) return emptyList()
    return cell.drop(1)
  }

  private fun widthOf(cell: List<Int>): Int = CharacterWidth.of(cell[0])

  private fun zeroWidthCount(cell: List<Int>): Int = cell.count { CharacterWidth.of(it) <= 0 }

  private fun charsOf(cell: List<Int>?): Int {
    if (cell == null) return 0
    return cell.sumOf { Character.charCount(it) }
  }
}

/** What a resize is asked: the text a shell printed, the screen it printed to, and the new one. */
private data class ReflowInput(
  val text: String,
  val columns: Int,
  val rows: Int,
  val newColumns: Int,
  val newRows: Int,
)

private fun assertReflowed(input: ReflowInput) {
  val fixture = EmulatorFixture(input.columns, input.rows)
  val text = input.text
  fixture.append(text.toByteArray(Charsets.UTF_8))
  val before = printedGlyphs(gridOf(fixture))
  fixture.resize(input.newColumns, input.newRows)
  val after = printedGlyphs(gridOf(fixture))
  assertEquals("printed glyphs of '${input.text}' at ${input.newColumns}x${input.newRows}", before, after)
  assertCursorInBounds(fixture, input)
}

private fun assertCursorInBounds(fixture: EmulatorFixture, input: ReflowInput) {
  val screen = screenOf(fixture)
  val cursor = screen.cursor
  val row = cursor.row
  val column = cursor.column
  assertTrue("cursor row $row outside 0 until ${input.newRows} after '${input.text}'", row in 0 until input.newRows)
  assertTrue(
    "cursor column $column outside 0 until ${input.newColumns} after '${input.text}'",
    column in 0 until input.newColumns,
  )
}

private fun gridOf(fixture: EmulatorFixture): TerminalGrid {
  val screen = screenOf(fixture)
  return screen.grid
}

private fun screenOf(fixture: EmulatorFixture): TerminalScreen {
  val emulator = fixture.emulator
  return emulator.screen
}

/**
 * What the screen prints, in reading order: every live row's code units with the blanks removed.
 *
 * A terminal's blanks are layout - a reflow trims a row's trailing ones and keeps a row's last
 * column blank when a wide character did not fit there - so the invariant is the glyphs themselves:
 * none is lost, duplicated, reordered or broken in half by a new width.
 */
private fun printedGlyphs(grid: TerminalGrid): String {
  val glyphs = StringBuilder()
  for (row in -grid.activeTranscriptRows until grid.screenRows) {
    val line = grid.rowAt(row)
    glyphs.append(textOf(line).filter { it != ' ' })
  }
  return glyphs.toString()
}

private fun reflowInputs(): Generator<ReflowInput> {
  val opening = Generator.zipWith(Generator.integers(2, 5), Generator.integers(2, 4)) { columns, rows ->
    columns to rows
  }
  val resizing = Generator.zipWith(Generator.integers(2, 6), Generator.integers(2, 5)) { columns, rows ->
    columns to rows
  }
  val screen = Generator.zipWith(opening, resizing) { opened, resized -> opened to resized }
  return Generator.zipWith(screen, printedTexts()) { (opened, resized), text ->
    val (columns, rows) = opened
    val (newColumns, newRows) = resized
    ReflowInput(text, columns, rows, newColumns, newRows)
  }
}

private fun printedTexts(): Generator<String> {
  val pieces = Generator.sampledFrom(PRINTED)
  val printed = Generator.listsOf(IntDistribution.uniform(0, PRINTED_LENGTH), pieces)
  return printed.map { codePoints -> codePoints.joinToString("") { codePoint -> glyphOf(codePoint) } + "\n" }
}

private fun generatorsOfCodePoints(): Generator<Int> = Generator.sampledFrom(ALPHABET)

private fun glyphOf(codePoint: Int): String = String(Character.toChars(codePoint))

private fun textOf(line: TerminalRow): String = String(line.text, 0, line.spaceUsed)

private const val WIDE = 2

/** COMBINING DIAERESIS: one java char, display width zero. */
private const val MARK = 0x0308

/** Commands in one scenario - the bound `CellUndoPropertyTest` puts on its notebook too. */
private const val COMMANDS = 24

/** The cap a column's marks are checked against, plus a margin so a run crosses it. */
private const val MOST_MARKS_STACKED = 20

private const val PRINTED_LENGTH = 40

/** ASCII, a wide BMP character, a wide surrogate pair, a narrow one, and two combining marks. */
private val ALPHABET = listOf('a'.code, ' '.code, 0x679C, 0x2070E, 0x1D11E, MARK, 0x0303)

/** The same vocabulary a shell prints, newlines included; the text always ends with one. */
private val PRINTED = listOf('a'.code, 'b'.code, ' '.code, 0x679C, 0x2070E, 0x1D11E, MARK, '\n'.code)

private val SHAPES = listOf(GridShape(2, 2, 6), GridShape(3, 3, 9), GridShape(5, 4, 10))

private val WRITE_KINDS = listOf(CommandKind.WRITE, CommandKind.WRITE, CommandKind.WRITE, CommandKind.STACK)

private val SCROLL_KINDS = listOf(CommandKind.WRITE, CommandKind.WRITE, CommandKind.STACK, CommandKind.SCROLL)
