package com.jupydroid.app.ui.terminal

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import kotlin.math.abs

/**
 * How wide the font draws one code point, in pixels, measured once and remembered - Termux's
 * `TerminalRenderer.asciiMeasures` precomputation (`termux-app@3df69d1d`), reached the same way.
 *
 * The terminal's own monospace family is 0.600 em a glyph, but the family holds no block or
 * box-drawing code point, so the platform falls back to a symbol font whose advance is 0.708 em: a
 * `█` measured on `SM-X216B` steps 17.35 px where the cell is 14.81. [fillsItsCells] is the question
 * a run boundary turns on - Termux's `fontWidthMismatch`, `TerminalRenderer.render` - and
 * [advanceOf] is summed for the run's own width, which `TerminalCanvas` scales into the columns the
 * grid gave it (ADR-0219).
 *
 * ```
 * val advances = rememberTerminalGlyphAdvances(textStyle)
 * advances.fillsItsCells('█'.code, cells = 1, pitch = cell.width)   // false: the fallback's glyph
 * ```
 *
 * The advance is read off two runs of the same glyph rather than one, exactly as
 * [terminalCellMetrics] reads the pitch: a lone glyph's layout is rounded to a whole pixel (14.0
 * where a run steps 14.81), and the difference over [ADVANCE_REPEATS] glyphs cancels it. A space is
 * measured the same way, so a run of blanks carries its own width instead of reading as empty.
 */
class TerminalGlyphAdvances(val measurer: TextMeasurer, val style: TextStyle) {
  private val ascii = FloatArray(ASCII_LIMIT) { Float.NaN }
  private val symbol = HashMap<Int, Float>()

  /** The code point's own advance at [style], in pixels. */
  fun advanceOf(codePoint: Int): Float {
    if (codePoint !in ascii.indices) return symbol.getOrPut(codePoint) { measuredAdvance(codePoint) }
    if (ascii[codePoint].isNaN()) ascii[codePoint] = measuredAdvance(codePoint)
    return ascii[codePoint]
  }

  /**
   * Whether the font's advance for [codePoint] matches the [cells] columns `wcwidth` gives it: the
   * boundary Termux's `fontWidthMismatch` splits a run at, at 5 % rather than its 1 % because a
   * Compose layout's width is read off whole pixels where a `Paint` measures floats.
   */
  fun fillsItsCells(codePoint: Int, cells: Int, pitch: Float): Boolean =
    abs(advanceOf(codePoint) / pitch - cells) <= MISMATCH_COLUMNS

  private fun measuredAdvance(codePoint: Int): Float {
    val glyph = String(Character.toChars(codePoint))
    val short = measure(glyph.repeat(ADVANCE_REPEATS))
    val long = measure(glyph.repeat(ADVANCE_REPEATS * 2))
    return (long - short) / ADVANCE_REPEATS
  }

  private fun measure(text: String): Float {
    val layout = measurer.measure(text, style, softWrap = false, maxLines = 1)
    return layout.getLineRight(0)
  }

  private companion object {
    /** One more than the last ASCII code point an 8-bit run can hold. */
    const val ASCII_LIMIT = 128

    /** Long enough that one glyph's whole-pixel rounding is a rounding error in its advance. */
    const val ADVANCE_REPEATS = 16

    /** A glyph this far from its cells' width is drawn at another advance, not merely rounded. */
    const val MISMATCH_COLUMNS = 0.05f
  }
}

/**
 * [TerminalGlyphAdvances] for one [style], held across redraws: a frame of opencode's splash holds
 * ~60 distinct code points and each costs two layouts to measure, so a table rebuilt on every
 * output chunk would measure the whole screen again for every spinner tick.
 */
@Composable
fun rememberTerminalGlyphAdvances(style: TextStyle): TerminalGlyphAdvances {
  val measurer = rememberTextMeasurer()
  return remember(measurer, style) { TerminalGlyphAdvances(measurer, style) }
}
