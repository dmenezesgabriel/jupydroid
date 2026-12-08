package com.jupydroid.app.html

import com.jupydroid.app.property.PropertyRuns
import com.jupydroid.app.richtext.CellAlignment
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.RichInline
import com.jupydroid.app.richtext.TableCell
import com.jupydroid.app.richtext.plainText
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a `text/html` output must not do, over the class of markup a kernel can send rather than the
 * one sample an example carried (ADR-0211).
 *
 * [HtmlDocument] states the rule itself: what a kernel sends is whatever some library chose to emit,
 * and it "must degrade rather than throw". So a fragment built from misordered, unclosed and
 * unknown tags still parses - and what it parses into keeps the two promises the renderer relies
 * on: a [RichBlock.Table] is a grid, padded to its widest row, and text inside a container is the
 * text a person sees, once.
 */
class HtmlFragmentsPropertyTest {
  /** No arrangement of tags is refused, and no table it produces is ragged. */
  @Test
  fun anyFragmentParsesIntoGrids() {
    PropertyRuns.forAll(fragments()) { fragment ->
      val blocks = HtmlDocument.parse(fragment)
      val tables = blocks.tables()
      tables.forEach { table -> assertGrid(fragment, table) }
    }
  }

  /** Rows of different widths are padded to the widest, which is what lets a renderer index by column. */
  @Test
  fun aTablePadsEveryRowToItsWidest() {
    PropertyRuns.forAll(tables()) { drawn -> assertPadded(drawn) }
  }

  /**
   * A table that holds no cell is not drawn as an empty frame; the output falls back to another
   * mime. An example test rather than a property, on purpose: the class is the handful of shapes a
   * library emits for an empty frame, and jetCheck refuses a domain that small - correctly, since a
   * generator that can only produce what a list already holds proves nothing the list does not.
   */
  @Test
  fun aTableWithNoCellsIsNoTable() {
    EMPTY_TABLES.forEach { source -> assertNoTable(source) }
  }

  /** A container tag has no shape of its own, so the text inside it is drawn once and beside its siblings. */
  @Test
  fun textInsideContainersSurvivesTheTreeBuilder() {
    PropertyRuns.forAll(texts()) { drawn ->
      val blocks = HtmlDocument.parse(drawn.source)
      assertEquals("'${drawn.source}'", drawn.text, blocks.text())
    }
  }

  /** A markdown parser hands inline HTML over one tag at a time; only `<img>` is a picture. */
  @Test
  fun onlyAnImageTagIsAnInlineImage() {
    PropertyRuns.forAll(taggedSources()) { drawn -> assertImageRule(drawn) }
  }

  private fun assertPadded(drawn: DrawnTable) {
    val table = parsedTable(drawn)
    val rows = table.rows
    val drawnRows = drawn.rows
    assertEquals("'${drawn.source}' rows", drawnRows.size, rows.size)
    rows.forEachIndexed { at, row -> assertEquals("'${drawn.source}' row $at", drawn.width, row.size) }
    drawnRows.forEachIndexed { at, cells -> assertRowKeepsItsCells(drawn, cells, rows[at]) }
    rows.forEach { row -> assertEveryCellIsRightAligned(drawn, row) }
  }

  private fun assertNoTable(source: String) {
    val blocks = HtmlDocument.parse(source)
    val tables = blocks.tables()
    assertTrue("'$source' was read as a table", tables.isEmpty())
  }

  private fun assertGrid(fragment: String, table: RichBlock.Table) {
    val rows = table.rows
    assertTrue("'$fragment' was read as a table with no rows", rows.isNotEmpty())
    val first = rows.first()
    rows.forEachIndexed { at, row -> assertEquals("'$fragment' row $at", first.size, row.size) }
  }

  private fun assertRowKeepsItsCells(drawn: DrawnTable, cells: List<DrawnCell>, row: List<TableCell>) {
    val kept = minOf(cells.size, row.size)
    (0 until kept).forEach { column -> assertCell(drawn, cells[column], row[column], column) }
    (kept until row.size).forEach { column -> assertPaddedCell(drawn, row[column], column) }
  }

  private fun assertCell(drawn: DrawnTable, drawnCell: DrawnCell, cell: TableCell, column: Int) {
    val inlines = cell.inlines
    assertEquals("'${drawn.source}' cell $column", drawnCell.text, inlines.plainText())
    assertEquals("'${drawn.source}' cell $column header", drawnCell.header, cell.isHeader)
  }

  private fun assertPaddedCell(drawn: DrawnTable, cell: TableCell, column: Int) {
    val inlines = cell.inlines
    assertEquals("'${drawn.source}' padded $column", "", inlines.plainText())
    assertFalse("'${drawn.source}' padded $column is a header", cell.isHeader)
  }

  private fun assertEveryCellIsRightAligned(drawn: DrawnTable, row: List<TableCell>) {
    row.forEach { cell -> assertEquals("'${drawn.source}'", CellAlignment.End, cell.alignment) }
  }

  private fun assertImageRule(drawn: Pair<String, String>) {
    val tag = drawn.first
    val source = drawn.second
    val image = HtmlDocument.inlineImage("<$tag src=\"$source\">")
    if (tag.lowercase() != "img") {
      assertNull("'<$tag src=…>' drew an image", image)
      return
    }
    val picture = requireNotNull(image) { "an img with src '$source' drew nothing" }
    assertEquals("'<img src=$source>'", source, picture.source)
  }

  private fun parsedTable(drawn: DrawnTable): RichBlock.Table {
    val blocks = HtmlDocument.parse(drawn.source)
    val tables = blocks.tables()
    return requireNotNull(tables.singleOrNull()) { "'${drawn.source}' was not read as a table" }
  }
}

/** Every table in these blocks, nested ones included - a quote or a list item can hold one. */
private fun List<RichBlock>.tables(): List<RichBlock.Table> = flatMap { block -> tablesIn(block) }

private fun tablesIn(block: RichBlock): List<RichBlock.Table> = when (block) {
  is RichBlock.Table -> listOf(block)
  is RichBlock.BlockQuote -> inQuote(block)
  is RichBlock.ListBlock -> inItems(block)
  is RichBlock.Heading -> emptyList()
  is RichBlock.Paragraph -> emptyList()
  is RichBlock.CodeBlock -> emptyList()
  RichBlock.ThematicBreak -> emptyList()
}

private fun inQuote(quote: RichBlock.BlockQuote): List<RichBlock.Table> {
  val children = quote.children
  return children.tables()
}

private fun inItems(list: RichBlock.ListBlock): List<RichBlock.Table> {
  val items = list.items
  return items.flatMap { item -> item.tables() }
}

/** Every character these blocks would draw, which a container must neither lose nor duplicate. */
private fun List<RichBlock>.text(): String = joinToString("") { block -> textOf(block) }

private fun textOf(block: RichBlock): String = when (block) {
  is RichBlock.Heading -> readText(block.inlines)
  is RichBlock.Paragraph -> readText(block.inlines)
  is RichBlock.CodeBlock -> block.code
  is RichBlock.BlockQuote -> quoteText(block)
  is RichBlock.ListBlock -> itemsText(block)
  is RichBlock.Table -> tableText(block)
  RichBlock.ThematicBreak -> ""
}

private fun quoteText(quote: RichBlock.BlockQuote): String {
  val children = quote.children
  return children.text()
}

private fun itemsText(list: RichBlock.ListBlock): String {
  val items = list.items
  return items.joinToString("") { item -> item.text() }
}

private fun tableText(table: RichBlock.Table): String {
  val rows = table.rows
  return rows.joinToString("") { row -> rowText(row) }
}

private fun rowText(row: List<TableCell>): String = row.joinToString("") { cell -> readText(cell.inlines) }

private fun readText(inlines: List<RichInline>): String = inlines.plainText()

/** The tag a drawn cell was written with: a header is a `<th>`, and every other cell a `<td>`. */
private val CELL_TAG = mapOf(true to "th", false to "td")

/** One cell of a drawn table: what it reads, and whether it was written as a `<th>`. */
private class DrawnCell(val text: String, val header: Boolean)

/** A table built with ragged rows, which is what hand-written markup and some libraries emit. */
private class DrawnTable(val rows: List<List<DrawnCell>>, private val grouped: Boolean) {
  val width: Int = rows.maxOf { it.size }

  val source: String = buildString {
    append("<table>")
    if (grouped) append("<tbody>")
    rows.forEach { row -> appendRow(row) }
    if (grouped) append("</tbody>")
    append("</table>")
  }

  private fun StringBuilder.appendRow(row: List<DrawnCell>) {
    append("<tr>")
    row.forEach { cell -> append(cellMarkup(cell)) }
    append("</tr>")
  }

  private fun cellMarkup(cell: DrawnCell): String {
    val name = CELL_TAG.getValue(cell.header)
    return "<$name>${cell.text}</$name>"
  }
}

/** One document to write: the tags wrapped around a run of text, outermost first. */
private class DrawnText(val text: String, tags: List<String>) {
  val source: String = tags.fold(text) { inner, tag -> "<$tag>$inner</$tag>" }
}

private fun tables(): Generator<DrawnTable> = Generator.zipWith(rows(), Generator.booleans()) { drawn, grouped ->
  DrawnTable(drawn, grouped)
}

private fun rows(): Generator<List<List<DrawnCell>>> = Generator.listsOf(IntDistribution.uniform(1, 3), row())

private fun row(): Generator<List<DrawnCell>> = Generator.listsOf(IntDistribution.uniform(1, 3), cell())

private fun cell(): Generator<DrawnCell> =
  Generator.zipWith(Generator.sampledFrom(CELL_TEXTS), Generator.booleans()) { text, header -> DrawnCell(text, header) }

private fun fragments(): Generator<String> =
  Generator.listsOf(IntDistribution.uniform(0, 10), Generator.sampledFrom(PIECES)).map { it.joinToString("") }

private fun texts(): Generator<DrawnText> {
  val tags = Generator.listsOf(IntDistribution.uniform(1, 3), Generator.sampledFrom(CONTAINER_TAGS))
  return Generator.zipWith(Generator.sampledFrom(TEXTS), tags) { text, drawn -> DrawnText(text, drawn) }
}

private fun sources(): Generator<String> = Generator.stringsOf(Generator.charsFrom("abc/._-1"))

private fun taggedSources(): Generator<Pair<String, String>> =
  Generator.zipWith(Generator.sampledFrom(TAGS), sources()) { tag, source -> tag to source }

private val CELL_TEXTS = listOf("a", "bb", "1", "2.0", "x y", "", "é")

private val TEXTS = listOf("hi", "a b", "ü", "one two three", "42")

/**
 * The tags a document can wrap text in without giving it a shape of its own - the same container set
 * [HtmlDocument] flattens, plus the paragraph that a loose run becomes anyway.
 */
private val CONTAINER_TAGS = listOf(
  "div", "span", "section", "article", "figure", "figcaption", "main", "center", "details", "p",
)

private val TAGS = listOf(
  "img", "b", "i", "p", "span", "div", "a", "td", "tr", "table", "br", "hr", "imgx", "IMG", "picture",
)

/** The shapes a table library emits when it has a table and nothing in it. */
private val EMPTY_TABLES = listOf(
  "<table></table>",
  "<table><tbody></tbody></table>",
  "<table><tr></tr></table>",
  "<table><tr> </tr></table>",
  "<table><thead><tr></tr></thead><tbody><tr></tr></tbody></table>",
)

/** Markup in every arrangement that matters: closed, unclosed, misordered, unknown and inert. */
private val PIECES = listOf(
  "<div>", "</div>", "<p>", "</p>", "<span>", "</span>", "<b>", "</b>", "<i>", "</i>",
  "<ul>", "</ul>", "<li>", "</li>", "<blockquote>", "</blockquote>", "<pre>", "</pre>",
  "<table>", "</table>", "<thead>", "</thead>", "<tbody>", "</tbody>", "<tr>", "</tr>",
  "<td>", "</td>", "<th>", "</th>", "<h1>", "</h1>", "<h6>", "</h6>", "<hr>", "<br>",
  "<img src=\"x.png\">", "<a href=\"y\">", "</a>", "text", " ", "\n", "ü", "<code>", "</code>",
  "<!-- comment -->", "<style>p{}</style>", "<script>x</script>",
  "<table><tr><td>x</td></tr><tr><td>y</td><td>z</td></tr></table>",
)
