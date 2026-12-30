package com.jupydroid.app.ui.terminal

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntSize
import com.jupydroid.app.terminal.CellStyle
import com.jupydroid.app.terminal.CharacterWidth
import com.jupydroid.app.terminal.TerminalColors
import com.jupydroid.app.terminal.TerminalEmulator
import com.jupydroid.app.terminal.TerminalGrid
import com.jupydroid.app.terminal.TerminalRow
import com.jupydroid.app.terminal.TerminalScreen
import com.jupydroid.app.ui.editor.codeTextStyle
import kotlin.math.abs

/**
 * The grid [emulator] holds, drawn as batched-run glyphs on a `Canvas` - 2d,
 * replacing `TerminalPaneScreen`'s plain `Text`-per-row stand-in. Mirrors `TerminalRenderer.render`'s
 * own run-batching loop (termux-app `3df69d1d`, Apache 2.0 - see `TerminalGrid`'s own citation): a
 * run boundary is a style change, not a character change, so equal-styled neighbours draw in one
 * [drawText] call rather than one per cell. `GlyphStyle.kt` is where a run's [CellStyle] becomes a
 * resolved colour pair and a Compose [TextStyle]; this file is layout and drawing only.
 *
 * **A run is drawn into the columns it was measured for, not at the grid's pitch.** The terminal's
 * monospace family is 0.600 em a glyph and holds no block or box-drawing code point, so the platform
 * falls back to a symbol font whose advance is 0.708 em - 17.35 px against a 14.81 px cell on the
 * tablet. Drawn at one cell per column, each such glyph landed 2.5 px further right than the last,
 * and a TUI's logo, its box border and its spinner came out as separated squares and a dashed row
 * (ADR-0219). `TerminalRenderer.render` answers the same way: it splits a run where a code point's
 * measured advance disagrees with `wcwidth`, and `drawTextRun` scales the run horizontally into its
 * columns. [TerminalGlyphAdvances] is that measurement, held across redraws.
 *
 * The caller is responsible for forcing a fresh draw on every mutation - `TerminalPaneScreen`'s own
 * `key(state.redraw)` wrapper, since `emulator.screen.grid` is mutated in place and this composable
 * has no state of its own to observe it by.
 *
 * The cell size is [terminalCellMetrics]'s real device measurement. [onGridSizeChanged] reports how
 * many whole cells this composable's own measured area holds - through a
 * `BoxWithConstraints` rather than a self-sized `Box`, since the grid this now draws is driven by
 * the container's real size instead of dictating it. **The IME genuinely shrinks it now**:
 * `imePadding()` sits on this composable's own `BoxWithConstraints`, the
 * same rule `TerminalExtraKeysRow`/`SymbolRow`/`NotebookBar` each already follow (their own inset,
 * not an ancestor's or a sibling's) - so a keyboard opening is just another size change, read by
 * the same [LaunchedEffect] that already answers a rotation, the way Termux's own
 * `TerminalView.onSizeChanged` -> `updateSize()` treats every size change alike.
 * An earlier compensation - adding the IME's bottom inset back before computing the grid - answered
 * a `Column` layout this file no longer has: `TerminalCanvas` and the input field were a weighted
 * `Column`, so the field's own `imePadding` shrank its `weight(1f)` sibling's incoming constraints
 * too: `imePadding` on a shared ancestor pulls a sibling's own height budget negative. A `Box`
 * replaced that `Column` - independent overlapping siblings, where
 * one child's own `imePadding` shrinks only its own layout - so the compensation was left cancelling
 * out a squeeze that could no longer reach it, measured actually inflating the grid past what the
 * pty had ever been told.
 *
 * **The analogy two paragraphs up was wrong, and it shipped a doubled IME inset.** This
 * composable is `TerminalPaneScreen`'s *content*, not a bottom bar - `TerminalExtraKeysRow` is the
 * bar, and it is the one `EditorScreen.kt`'s own rule names: *"every other surface that can be on
 * screen under an IME carries its own `imePadding`... so the cell list has never had to"* (the
 * main content does, unless no bottom bar exists at all). `TerminalPaneScreen` always has one, so
 * this file's own `imePadding` here was reserving the keyboard's height a second time on top of
 * what `Scaffold`'s content padding already reflects from the bar's own growth - measured on
 * device, not re-read from source, at a 27-row shrink where one keyboard's worth is closer to 19
 * (`TerminalPaneScreenTest`, the finding about the double-counted IME inset). Left
 * unchanged here on purpose: `TerminalPaneScreen` now consumes the inset before this composable
 * ever sees it (`Modifier.consumeWindowInsets(WindowInsets.ime)`), so this `imePadding` becomes a
 * no-op there while staying correct for this composable's own isolated test and any other caller
 * with no bottom bar of its own.
 *
 * Reporting is layout-only: the caller decides what a changed grid means
 * ([com.jupydroid.app.ui.terminal.TerminalPaneViewModel.resize] is `TerminalPaneScreen`'s), keeping
 * this file "layout and drawing only" as its own opening line still claims.
 *
 * **A transparent [Text] per row sits over the same grid, and is the point rather than an
 * accident.** `Canvas` carries no semantics of its own, so a screen reader - and every existing
 * test/Maestro flow built against `onNodeWithText` before this sub-step - would otherwise find
 * nothing here at all. `color = Color.Transparent` keeps the pixels the `Canvas` alone draws;
 * The reason for one node per row rather than one blob - a screen reader must not read a
 * whole screenful as one utterance - applies exactly as it did before this replaced `Text`s that
 * were themselves visible.
 *
 * ```
 * TerminalCanvas(
 *   emulator = viewModel.emulator,
 *   onGridSizeChanged = { grid, cell -> viewModel.resize(grid, cell.width.roundToInt(), cell.height.roundToInt()) },
 * )
 * ```
 *
 * @param textStyle [codeTextStyle]'s own default for every other caller; the terminal's own
 *   font-size setting is what `TerminalPaneScreen` resolves and passes
 *   here instead, one style shared by both [terminalCellMetrics]'s measurement and the glyphs
 *   themselves so the two can never drift apart.
 * @param topRow the external row this draws at its own top edge - `0` is the live screen
 *   (every existing caller's default), negative is scrollback. The
 *   cursor is drawn only at `topRow == 0`: its own row is always among the *live* screen's
 *   external rows, so scrolling away from `0` moves it out of the window this draws, the same
 *   side effect Termux's own `TerminalRenderer.render` gets for free from iterating
 *   `[topRow, topRow + rows)` - made an explicit condition here since this file's loop bounds
 *   are a parameter now rather than always `0`.
 * @param selection what a long press selected, drawn reversed, or `null` for nothing.
 * @param advances how wide this screen's font draws each code point, and the style it measures and
 *   draws with - one object because a table measured at another style would scale every run by the
 *   wrong factor. `TerminalPaneBody` holds one for the screen so the table outlives a redraw; a
 *   caller that passes nothing gets one for this composition.
 */
@Composable
fun TerminalCanvas(
  emulator: TerminalEmulator,
  onGridSizeChanged: (grid: IntSize, cellPixels: Size) -> Unit = { _, _ -> },
  modifier: Modifier = Modifier,
  advances: TerminalGlyphAdvances = rememberTerminalGlyphAdvances(codeTextStyle()),
  topRow: Int = 0,
  selection: TerminalTextSelection? = null,
) {
  val cell = terminalCellMetrics(advances.style)
  val renderer = GlyphRenderer(cell, advances, emulator.screen.colors, selection)
  val screen = emulator.screen

  BoxWithConstraints(modifier = modifier.imePadding()) {
    val gridSize = terminalGridSize(IntSize(constraints.maxWidth, constraints.maxHeight), cell)
    LaunchedEffect(gridSize, cell) { onGridSizeChanged(gridSize, cell) }
    TerminalScreenCanvas(emulator, screen, topRow, renderer)
    TerminalRowTexts(screen.grid, topRow, screen.rows, advances.style)
  }
}

/**
 * The grid's glyphs and its block cursor, drawn in one [Canvas] layer: the caller
 * [TerminalCanvas] has already resolved the cell metrics and the run renderer.
 */
@Composable
private fun BoxScope.TerminalScreenCanvas(
  emulator: TerminalEmulator,
  screen: TerminalScreen,
  topRow: Int,
  renderer: GlyphRenderer,
) {
  Canvas(modifier = Modifier.matchParentSize()) {
    drawRect(Color(renderer.colors.at(CellStyle.COLOR_INDEX_BACKGROUND)))
    for (row in topRow until topRow + screen.rows) drawRow(screen.grid, row, topRow, screen.columns, renderer)
    if (topRow == 0 && emulator.isCursorEnabled) {
      drawCursor(screen.grid, screen.cursor.row, screen.cursor.column, renderer)
    }
  }
}

/**
 * One transparent [Text] per live row, over the same grid - the semantics layer `Canvas` has none
 * of, so a screen reader and `onNodeWithText` can still read the screen (`TerminalCanvas`'s own
 * reason). Drawing nothing is the point: the canvas alone paints the pixels.
 */
@Composable
private fun TerminalRowTexts(grid: TerminalGrid, topRow: Int, rows: Int, textStyle: TextStyle) {
  Column {
    for (row in topRow until topRow + rows) {
      Text(text = textOfRow(grid.rowAt(row)), style = textStyle, color = Color.Transparent)
    }
  }
}

/** What every run needs to draw itself - one parameter instead of five, kept under detekt's cap. */
internal class GlyphRenderer(
  val cell: Size,
  val advances: TerminalGlyphAdvances,
  val colors: TerminalColors,
  val selection: TerminalTextSelection?,
) {
  val measurer: TextMeasurer get() = advances.measurer
  val textStyle: TextStyle get() = advances.style

  fun advanceOf(codePoint: Int): Float = advances.advanceOf(codePoint)

  fun fillsItsCells(codePoint: Int, cells: Int): Boolean = advances.fillsItsCells(codePoint, cells, cell.width)

  /**
   * Draws [text] into [columns] cells of the grid: at the cell pitch when the font's own advance
   * already agrees with it, and scaled horizontally into the columns the run was measured for when
   * it does not - `TerminalRenderer.drawTextRun`'s `canvas.scale(runWidthColumns / mes, 1.f)`, whose
   * pivot this keeps at the run's own left edge rather than at the canvas origin.
   *
   * A glyph the fallback font drew at another advance is therefore drawn in the cell its column
   * names, block art and box drawing included; ordinary text measures its own columns and takes the
   * unscaled path, so a screen holding no such glyph is drawn exactly as it was (ADR-0219).
   */
  fun DrawScope.drawIntoColumns(text: String, columns: Int, measuredWidth: Float, topLeft: Offset, style: TextStyle) {
    val drawnColumns = measuredWidth / cell.width
    if (measuredWidth <= 0f || abs(drawnColumns - columns) <= columns * SCALE_TOLERANCE) {
      drawText(measurer, text, topLeft, style)
      return
    }
    val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
    scale(scaleX = columns / drawnColumns, scaleY = 1f, pivot = topLeft) { drawText(layout, topLeft = topLeft) }
  }
}

/**
 * One glyph of a row: the code point, the columns `wcwidth` gives it, and the index into the row's
 * chars it ends at - the combining marks a column carries included, as `RowText.findStartOfColumn`
 * assigns them to the glyph they modify.
 */
internal class Glyph(val codePoint: Int, val cells: Int, val endIndex: Int)

/**
 * One run of equal-styled columns whose glyphs were measured alike: where it starts and ends in both
 * columns and chars, and how wide the font draws it - the width [drawRun] scales into its columns,
 * `TerminalRenderer.drawTextRun`'s `mes`.
 */
internal class Run(
  val startColumn: Int,
  val endColumn: Int,
  val startIndex: Int,
  val endIndex: Int,
  val measuredWidth: Float,
)

/**
 * What one row's run walk reads: the grid row, the columns it draws, and the renderer that knows how
 * wide each glyph is. One object per row keeps the walk's helpers under detekt's parameter cap
 * without a second way to ask the same question.
 */
private class RowRuns(
  private val grid: TerminalGrid,
  private val rowIndex: Int,
  private val row: TerminalRow,
  private val columns: Int,
  private val renderer: GlyphRenderer,
) {
  /** The row's own chars, which a run's drawn text is a slice of. */
  val chars: CharArray get() = row.text

  fun styleAt(column: Int): CellStyle = shownStyleAt(grid, rowIndex, column, renderer.selection)

  /**
   * The run that starts at [column] in [runStyle]: it ends at the grid's edge, where the style
   * changes, where a glyph's own advance stops matching the columns `wcwidth` gave it - Termux's
   * `fontWidthMismatch` boundary, which is what keeps a block from being scaled together with the
   * spaces around it - or where the next glyph is one the terminal inks itself rather than one the
   * font draws, so an ink run never shares the scaling a text run takes.
   */
  fun runAt(column: Int, index: Int, runStyle: CellStyle): Run {
    val first = glyphAt(row.text, index, row.spaceUsed)
    val mismatched = isMismatched(first)
    val inksItself = CellGlyphs.drawsItself(first.codePoint)
    var endColumn = column + first.cells
    var endIndex = first.endIndex
    var measured = renderer.advanceOf(first.codePoint)
    while (endColumn < columns) {
      val next = glyphAt(row.text, endIndex, row.spaceUsed)
      if (endsRun(next, endColumn, runStyle, mismatched, inksItself)) break
      measured += renderer.advanceOf(next.codePoint)
      endColumn += next.cells
      endIndex = next.endIndex
    }
    return Run(column, endColumn, index, endIndex, measured)
  }

  /** The three conditions a run ends on: its style, a width disagreement, or a glyph the terminal inks. */
  private fun endsRun(
    next: Glyph,
    column: Int,
    runStyle: CellStyle,
    mismatched: Boolean,
    inksItself: Boolean,
  ): Boolean = styleAt(column) != runStyle ||
    isMismatched(next) != mismatched ||
    CellGlyphs.drawsItself(next.codePoint) != inksItself

  private fun isMismatched(glyph: Glyph): Boolean = !renderer.fillsItsCells(glyph.codePoint, glyph.cells)
}

/**
 * [rowIndex] is the external row read from [grid] (negative once scrolled back); [topRow] is
 * what [TerminalCanvas] currently has at its own top edge, so `rowIndex - topRow` - never
 * negative, since the loop that calls this never passes a [rowIndex] below [topRow] - is where
 * this actually draws, the pixel row staying `0`-based regardless of how far into scrollback
 * [rowIndex] reaches.
 */
private fun DrawScope.drawRow(grid: TerminalGrid, rowIndex: Int, topRow: Int, columns: Int, renderer: GlyphRenderer) {
  val runs = RowRuns(grid, rowIndex, grid.rowAt(rowIndex), columns, renderer)
  var column = 0
  var index = 0
  while (column < columns) {
    val runStyle = runs.styleAt(column)
    val run = runs.runAt(column, index, runStyle)
    drawRun(runs.chars, rowIndex - topRow, run, runStyle, renderer)
    column = run.endColumn
    index = run.endIndex
  }
}

/**
 * The cell's style as drawn: `TerminalRenderer.render` (termux-app `3df69d1d`) draws a selected run
 * with reverse video, which is the cell's own [CellStyle.INVERSE] bit flipped. Folding it into the
 * style also splits a run where the selection starts or ends.
 */
private fun shownStyleAt(grid: TerminalGrid, row: Int, column: Int, selection: TerminalTextSelection?): CellStyle {
  val style = grid.styleAt(row, column)
  if (selection?.covers(column, row) != true) return style
  return CellStyle.encode(style.foreColor, style.backColor, style.effect xor CellStyle.INVERSE)
}

/**
 * One run of equal-styled columns: a background rect only when it differs from the terminal's own
 * default (`TerminalRenderer.drawTextRun`'s own "only draw non-default background"), then the run's
 * glyphs - skipped entirely under [CellStyle.INVISIBLE], which the reference also draws nothing for.
 *
 * A run the terminal inks itself (the block elements, [CellGlyphs]) is drawn as shapes in the cells
 * it occupies rather than as text: that is what makes a block reach its cell's own edges, so two
 * stacked rows meet and two adjacent blocks do not leave the fallback font's seam (ADR-0228).
 */
private fun DrawScope.drawRun(
  chars: CharArray,
  rowIndex: Int,
  run: Run,
  runStyle: CellStyle,
  renderer: GlyphRenderer,
) {
  val topLeft = Offset(run.startColumn * renderer.cell.width, rowIndex * renderer.cell.height)
  val (foreColor, backColor) = resolvedRunColors(runStyle, renderer.colors)
  if (backColor != renderer.colors.at(CellStyle.COLOR_INDEX_BACKGROUND)) {
    drawRunBackground(run, rowIndex, backColor, renderer.cell)
  }
  if (runStyle.effect and CellStyle.INVISIBLE != 0) return
  if (CellGlyphs.drawsItself(Character.codePointAt(chars, run.startIndex))) {
    drawInkRun(chars, run, rowIndex, Color(foreColor), renderer)
    return
  }
  val text = String(chars, run.startIndex, run.endIndex - run.startIndex)
  val drawnStyle = styleFor(renderer.textStyle, runStyle, foreColor)
  with(renderer) { drawIntoColumns(text, run.endColumn - run.startColumn, run.measuredWidth, topLeft, drawnStyle) }
}

/** A run's non-default background, on the same whole-pixel cell grid as its ink. */
private fun DrawScope.drawRunBackground(run: Run, rowIndex: Int, backColor: Int, cell: Size) {
  val pixels = CellPixels.covering(run.startColumn, run.endColumn - run.startColumn, rowIndex, cell)
  val rect = pixels.box
  drawRect(Color(backColor), topLeft = Offset(rect.left, rect.top), size = Size(rect.width, rect.height))
}

/**
 * `TerminalRenderer.render`'s `invertCursorTextColor` (termux-app `3df69d1d`): the block keeps
 * the glyph it sits on legible by repainting it over the block in the run's resolved *back*
 * colour - a `vi` cursor resting on a letter shows the letter reversed, not a hole. Either
 * half of a wide character counts as inside the cursor (the reference's `insideCursor`), so the
 * block spans the glyph's own columns rather than the cursor's one cell, and an
 * [CellStyle.INVISIBLE] cell stays invisible - [drawRun]'s own rule.
 */
private fun DrawScope.drawCursor(grid: TerminalGrid, row: Int, column: Int, renderer: GlyphRenderer) {
  val terminalRow = grid.rowAt(row)
  val index = terminalRow.findStartOfColumn(column)
  val onSecondHalf = column > 0 && terminalRow.findStartOfColumn(column - 1) == index
  val glyphColumn = when (onSecondHalf) {
    true -> column - 1
    false -> column
  }
  val glyph = glyphAt(terminalRow.text, index, terminalRow.spaceUsed)
  val topLeft = Offset(glyphColumn * renderer.cell.width, row * renderer.cell.height)
  val size = Size(glyph.cells * renderer.cell.width, renderer.cell.height)
  val pixels = CellPixels.covering(glyphColumn, glyph.cells, row, renderer.cell)
  val rect = pixels.box
  drawRect(
    Color(renderer.colors.at(CellStyle.COLOR_INDEX_CURSOR)),
    topLeft = Offset(rect.left, rect.top),
    size = Size(rect.width, rect.height),
  )
  paintCursoredGlyph(grid, row, column, CursorBox(glyph, index, topLeft, size, pixels), renderer)
}

/** The glyph a cursor sits on, its first index, its cell box's fractional origin and its pixel box. */
private class CursorBox(val glyph: Glyph, val index: Int, val topLeft: Offset, val size: Size, val pixels: CellPixels)

/**
 * The glyph under the cursor, painted in the run's back colour - as the block's own shapes when the
 * terminal inks it, so a `vi` cursor on a block shows a block reversed rather than a hole.
 */
private fun DrawScope.paintCursoredGlyph(
  grid: TerminalGrid,
  row: Int,
  column: Int,
  box: CursorBox,
  renderer: GlyphRenderer,
) {
  val style = grid.styleAt(row, column)
  if (style.effect and CellStyle.INVISIBLE != 0) return
  val glyph = box.glyph
  val ink = resolvedRunColors(style, renderer.colors).second
  if (CellGlyphs.drawsItself(glyph.codePoint)) {
    drawInkGlyph(glyph, box.pixels, Color(ink))
    return
  }
  val terminalRow = grid.rowAt(row)
  val text = String(terminalRow.text, box.index, glyph.endIndex - box.index)
  val drawnStyle = styleFor(renderer.textStyle, style, ink)
  with(renderer) { drawIntoColumns(text, glyph.cells, advanceOf(glyph.codePoint), box.topLeft, drawnStyle) }
}

/**
 * The glyph that starts at [index]: its code point, the columns `wcwidth` gives it, and the index it
 * ends at with the combining marks that column carries - `RowText.findStartOfColumn`'s own
 * assignment of them. A row whose chars run out is blank to the grid's last column, which is what
 * `RowText`'s own trailing blanks are.
 */
internal fun glyphAt(chars: CharArray, index: Int, used: Int): Glyph {
  if (index >= used) return Glyph(SPACE_CODE_POINT, 1, index + 1)
  val codePoint = Character.codePointAt(chars, index)
  var end = index + Character.charCount(codePoint)
  while (end < used && CharacterWidth.at(chars, end) == 0) end += Character.charCount(Character.codePointAt(chars, end))
  return Glyph(codePoint, CharacterWidth.of(codePoint).coerceAtLeast(1), end)
}

/** The blank a row draws past its own chars. */
private const val SPACE_CODE_POINT = 0x20

/** How far a run's drawn width may differ from its own columns before it is scaled into them. */
private const val SCALE_TOLERANCE = 0.01f
