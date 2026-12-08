package com.jupydroid.app.markdown

import com.jupydroid.app.property.PropertyRuns
import com.jupydroid.app.richtext.CellAlignment
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.TableCell
import com.jupydroid.app.richtext.plainText
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A pipe table is a grid for every table a person can write, not only for the well-formed one an
 * example carried (ADR-0211).
 *
 * The contract is [RichBlock.Table]'s own sentence - "every row the same length so a renderer can
 * treat it as a grid" - and the inputs that test it are hand-written rows that do not match the
 * header: more cells than it (a stray `|`), fewer (a forgotten one), an empty cell, and a cell whose
 * pipe is escaped. What a cell reads is read through [plainText], the same walk a paragraph takes,
 * so nothing here depends on how the cells were built.
 */
class MarkdownTablePropertyTest {
  /** A header is always read, so a table is never a block with nothing in it. */
  @Test
  fun everyTableIsAGridWithExactlyOneHeaderRow() {
    PropertyRuns.forAll(tables()) { drawn -> assertGrid(drawn) }
  }

  /** Every cell keeps the text written into it, and takes its column's own alignment. */
  @Test
  fun everyCellKeepsItsTextAndItsColumnsAlignment() {
    PropertyRuns.forAll(tables()) { drawn -> assertCells(drawn) }
  }

  private fun assertGrid(drawn: DrawnTable) {
    val rows = parsed(drawn).rows
    assertTrue("'${drawn.source}' was read as no rows", rows.isNotEmpty())
    rows.forEachIndexed { at, row -> assertEquals("'${drawn.source}' row $at", drawn.columnCount, row.size) }
    val header = rows.first()
    assertTrue("'${drawn.source}' header", header.all { it.isHeader })
    val body = rows.drop(1)
    body.forEach { row -> assertTrue("'${drawn.source}' body", row.none { it.isHeader }) }
  }

  private fun assertCells(drawn: DrawnTable) {
    val table = parsed(drawn)
    val rows = table.rows
    val header = rows.first()
    val drawnHeader = drawn.header
    drawnHeader.forEachIndexed { column, text -> assertHeaderCell(drawn, header[column], text, column) }
    val drawnBody = drawn.body
    drawnBody.forEachIndexed { at, cells -> assertRowKeepsItsCells(drawn, cells, rows[at + 1]) }
    rows.forEachIndexed { at, row -> assertRowAlignment(drawn, row, at == 0) }
  }

  private fun assertHeaderCell(drawn: DrawnTable, cell: TableCell, text: String, column: Int) {
    val inlines = cell.inlines
    assertEquals("'${drawn.source}' header $column", readBack(text), inlines.plainText())
  }

  private fun assertRowKeepsItsCells(drawn: DrawnTable, cells: List<String>, row: List<TableCell>) {
    val kept = minOf(cells.size, row.size)
    (0 until kept).forEach { column -> assertBodyCell(drawn, row[column], cells[column], column) }
    (kept until row.size).forEach { column -> assertPaddedCell(drawn, row[column], column) }
  }

  private fun assertBodyCell(drawn: DrawnTable, cell: TableCell, text: String, column: Int) {
    val inlines = cell.inlines
    assertEquals("'${drawn.source}' body $column", readBack(text), inlines.plainText())
  }

  private fun assertPaddedCell(drawn: DrawnTable, cell: TableCell, column: Int) {
    val inlines = cell.inlines
    assertEquals("'${drawn.source}' padded $column", "", inlines.plainText())
  }

  private fun assertRowAlignment(drawn: DrawnTable, row: List<TableCell>, header: Boolean) {
    row.forEachIndexed { column, cell ->
      assertEquals("'${drawn.source}' column $column", drawn.alignmentAt(header, column), cell.alignment)
    }
  }

  private fun parsed(drawn: DrawnTable): RichBlock.Table {
    val blocks = MarkdownDocument.parse(drawn.source)
    return blocks.single() as RichBlock.Table
  }

  /** `\|` is how a pipe is written inside a cell; the splitter hands the cell the pipe itself. */
  private fun readBack(cell: String): String = cell.replace("\\|", "|")
}

/** One table to write: its header, its delimiter's alignment per column, and its body rows. */
private class DrawnTable(val header: List<String>, val columns: List<Delimiter>, val body: List<List<String>>) {
  val columnCount: Int = header.size

  val source: String = buildString {
    appendLine(row(header))
    appendLine(row(columns.map { it.marker }))
    body.forEach { appendLine(row(it)) }
  }

  fun alignmentAt(header: Boolean, column: Int): CellAlignment = columns[column].alignmentFor(header)

  private fun row(cells: List<String>): String = "| " + cells.joinToString(" | ") + " |"
}

/** A column's delimiter, and what its cells are aligned to. */
private enum class Delimiter(val marker: String, private val alignment: CellAlignment?) {
  NONE("---", null),
  START(":--", CellAlignment.Start),
  CENTER(":-:", CellAlignment.Center),
  END("--:", CellAlignment.End),
  ;

  /**
   * A column with no colon gets no `align` from the format, and `base.css` sets none either, so
   * what draws is HTML's default: a `<th>` centred and a `<td>` at the start.
   */
  fun alignmentFor(header: Boolean): CellAlignment {
    val drawn = alignment
    return drawn ?: CellAlignment.Center.takeIf { header } ?: CellAlignment.Start
  }
}

private fun tables(): Generator<DrawnTable> = Generator.integers(1, 4).flatMap { columns -> tableWith(columns) }

private fun tableWith(columns: Int): Generator<DrawnTable> {
  val headAndColumns = Generator.zipWith(headers(columns), delimiters(columns)) { header, drawn -> header to drawn }
  return headAndColumns.flatMap { pair -> withBody(pair, columns) }
}

private fun withBody(pair: Pair<List<String>, List<Delimiter>>, columns: Int): Generator<DrawnTable> {
  val bodies = Generator.listsOf(IntDistribution.uniform(0, 3), rows(columns))
  return bodies.map { body -> DrawnTable(pair.first, pair.second, body) }
}

private fun headers(columns: Int): Generator<List<String>> =
  Generator.listsOf(IntDistribution.uniform(columns, columns), Generator.sampledFrom(HEADER_CELLS))

private fun delimiters(columns: Int): Generator<List<Delimiter>> =
  Generator.listsOf(IntDistribution.uniform(columns, columns), Generator.sampledFrom(Delimiter.entries))

/** At least one cell, and as many as two more than the header: a row can be shorter or longer. */
private fun rows(columns: Int): Generator<List<String>> =
  Generator.listsOf(IntDistribution.uniform(1, columns + 2), Generator.sampledFrom(BODY_CELLS))

private val HEADER_CELLS = listOf("a", "bb", "1", "2.0", "x y", "a\\|b", "-", "é", "cols")

private val BODY_CELLS = HEADER_CELLS + listOf("", "0")
