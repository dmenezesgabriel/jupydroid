package com.jupydroid.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jupydroid.app.richtext.CellAlignment
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.TableCell
import com.jupydroid.app.richtext.toAnnotatedString
import com.jupydroid.app.theme.Spacing

/**
 * Draws a table the way Jupyter draws one, read off its stylesheet rather than invented:
 * no gridlines at all (`.jp-RenderedHTMLCommon table { border: none }`), a rule under the
 * header cells (`thead { border-bottom }`), striped body rows (`tbody tr:nth-child(odd|even)`),
 * bold headers and `0.5em` of padding (`packages/rendermime/style/base.css:426-476`). Where each
 * cell's text sits is the cell's own [TableCell.alignment], because JupyterLab right-aligns an HTML
 * output's cells and leaves a markdown table's to its delimiter row.
 *
 * It scrolls sideways rather than shrinking to fit, matching `.jp-OutputArea-output`'s
 * `overflow-x: auto` and the same choice already made for a code block: a squeezed column of
 * numbers is harder to read than one you drag.
 */
@Composable
fun RichTable(table: RichBlock.Table, modifier: Modifier = Modifier) {
  val columnCount = table.rows.firstOrNull()?.size ?: return
  val stripe = MaterialTheme.colorScheme.surfaceVariant
  val rule = MaterialTheme.colorScheme.outlineVariant
  val striped = remember(table) { table.rows.stripedRows() }
  Layout(
    modifier = modifier.horizontalScroll(rememberScrollState()),
    // Backgrounds and the header rule ride on the cells rather than being drawn behind the
    // table, because every cell is measured to fill its slot exactly - so they tile into
    // full-width stripes with no second pass over the geometry.
    content = {
      TableRows(table = table, stripe = stripe, rule = rule, striped = striped)
    },
    measurePolicy = { measurables, _ -> measureGrid(measurables, columnCount) },
  )
}

/**
 * Every row of the table, the stripes taken from [striped] - each row under `thead` or in the body
 * it belongs to.
 */
@Composable
private fun TableRows(table: RichBlock.Table, stripe: Color, rule: Color, striped: Set<Int>) {
  val rows = table.rows
  rows.forEachIndexed { row, cells ->
    val background = when (row in striped) {
      true -> stripe
      false -> TRANSPARENT
    }
    TableRow(cells = cells, background = background, rule = rule)
  }
}

/**
 * One row's cells.
 *
 * The underlining is a header-row fact, not a per-`th` one: a pandas index cell is a header cell in
 * a body row, and ruling each one draws a line across the middle of the table.
 */
@Composable
private fun TableRow(cells: List<TableCell>, background: Color, rule: Color) {
  val underlined = cells.isHeaderRow()
  cells.forEach { CellText(it, background, rule, underlined) }
}

/**
 * The rows JupyterLab tints, by its own rule: `tbody tr:nth-child(even)`
 * (`packages/rendermime/style/base.css:470-476`). The count starts inside the body, so the
 * *second* data row is the first tinted one and the header takes no part in it.
 */
internal fun List<List<TableCell>>.stripedRows(): Set<Int> {
  var body = 0
  return indices.filterTo(mutableSetOf()) { row ->
    !this[row].isHeaderRow() && body++ % 2 == 1
  }
}

/** All-header, so `thead`. One header cell among data cells is a pandas row index. */
private fun List<TableCell>.isHeaderRow(): Boolean = isNotEmpty() && all { it.isHeader }

/**
 * The rule under a header cell is drawn rather than composed, for the reason a block quote's
 * is: a divider would need a row of its own and a width nobody knows until the cell is laid out.
 */
@Composable
private fun CellText(cell: TableCell, background: Color, rule: Color, underlined: Boolean) {
  val underline = Modifier.drawBehind { drawHeaderRule(rule) }.takeIf { underlined } ?: Modifier
  Text(
    text = cell.inlines.toAnnotatedString(richInlineStyles()),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurface,
    fontWeight = FontWeight.Bold.takeIf { cell.isHeader },
    textAlign = cell.alignment.asTextAlign(),
    modifier = Modifier.background(background).then(underline).padding(CELL_PADDING),
  )
}

private fun CellAlignment.asTextAlign(): TextAlign = when (this) {
  CellAlignment.Start -> TextAlign.Start
  CellAlignment.Center -> TextAlign.Center
  CellAlignment.End -> TextAlign.End
}

private fun DrawScope.drawHeaderRule(color: Color) {
  val width = HEADER_RULE_WIDTH.toPx()
  val y = size.height - width / 2
  drawLine(color, Offset(0f, y), Offset(size.width, y), width)
}

/** No stripe: the table draws on whatever it was placed on. */
private val TRANSPARENT = Color.Transparent

private val CELL_PADDING = Spacing.sm

/** A hairline under a table's header row - `--jp-border-width`, which the reference sets to 1px. */
private val HEADER_RULE_WIDTH = 1.dp
