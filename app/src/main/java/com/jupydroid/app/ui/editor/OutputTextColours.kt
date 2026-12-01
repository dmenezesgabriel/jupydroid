package com.jupydroid.app.ui.editor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.jupydroid.app.terminal.CellStyle
import com.jupydroid.app.terminal.TerminalPalette
import com.jupydroid.app.ui.terminal.resolvedColor
import com.jupydroid.app.ui.terminal.textDecorationFor

/**
 * This output's text with the colours its escapes asked for laid over it.
 *
 * A function of the palette rather than of the theme, so the choice of light or dark stays in the
 * composable and this stays testable on the JVM.
 *
 * ```
 * output.coloured(TerminalPalette.VS_CODE_DARK)
 * ```
 */
fun RenderedOutput.Text.coloured(palette: TerminalPalette): AnnotatedString {
  if (runs.isEmpty()) return AnnotatedString(text)
  return AnnotatedString(text, runs.map { AnnotatedString.Range(it.style.outputSpanStyle(palette), it.start, it.end) })
}

/**
 * What one SGR style draws as in an output - VS Code's notebook renderer, which is not the
 * terminal's (vscode@3f3380c6 `extensions/notebook-renderers/src/ansi.ts`, and the `.code-*` rules
 * in `src/index.ts`):
 *
 * - **Bold is weight only.** `.code-bold` sets `font-weight` and the colour stays the one asked for,
 *   where a terminal promotes a bold 0-7 to its bright twin.
 * - **The default colours are the output's own**, so an unset colour draws no span: `onSurface` or
 *   the error tint shows through, rather than the terminal's foreground.
 * - **Inverse swaps what is set**, as `reverseForegroundAndBackgroundColors` does, so a red
 *   foreground becomes a red background and the text keeps the output's colour.
 * - **Dim, blink and hidden draw nothing**: `ansi.ts` gives them classes and the stylesheet no rule.
 */
internal fun CellStyle.outputSpanStyle(palette: TerminalPalette): SpanStyle {
  val inverse = effect and CellStyle.INVERSE != 0
  return SpanStyle(
    color = outputColor(backColor.takeIf { inverse } ?: foreColor, palette),
    background = outputColor(foreColor.takeIf { inverse } ?: backColor, palette),
    fontWeight = FontWeight.Bold.takeIf { effect and CellStyle.BOLD != 0 },
    fontStyle = FontStyle.Italic.takeIf { effect and CellStyle.ITALIC != 0 },
    textDecoration = textDecorationFor(effect),
  )
}

private fun outputColor(indexOrArgb: Int, palette: TerminalPalette): Color =
  Color.Unspecified.takeIf { indexOrArgb in TERMINAL_OWN_COLORS } ?: Color(resolvedColor(indexOrArgb, palette::at))

/** The three entries a terminal names for itself; in an output they mean "the output's own". */
private val TERMINAL_OWN_COLORS = CellStyle.COLOR_INDEX_FOREGROUND..CellStyle.COLOR_INDEX_CURSOR

/** How a text output's block is set apart from the cell around it. */
enum class OutputTextFrame {
  /** Ordinary output: no frame. */
  PLAIN,

  /** An error in one colour, filled with the error tint so a monospace wall of text is findable. */
  TINTED,

  /** An error carrying its own colours, on the surface with an error-coloured rule at its edge. */
  RULED,
}

/**
 * The frame this output draws in.
 *
 * **A coloured error is ruled, not tinted**, because the tint costs its colours their contrast: ANSI
 * red `#CD3131` - most of an IPython traceback - is 2.97:1 on the dark error tint `#3A1D1D` and
 * 3.61:1 on the dark surface, which is where VS Code draws it, with no fill at all
 * (vscode@3f3380c6 `extensions/notebook-renderers/src/index.ts`, `.traceback`). The rule keeps it
 * findable at a glance, which is what the tint was for.
 *
 * ```
 * RenderedOutput.Text("ValueError: bad", isError = true).frame()   // TINTED
 * ```
 */
fun RenderedOutput.Text.frame(): OutputTextFrame = OutputTextFrame.PLAIN.takeIf { !isError }
  ?: OutputTextFrame.TINTED.takeIf { runs.isEmpty() }
  ?: OutputTextFrame.RULED
