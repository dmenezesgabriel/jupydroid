package com.jupydroid.app.ui.editor

import androidx.compose.ui.text.TextLayoutResult
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageSignatureHelp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What a field is asked to do is one value when a caller asks the same thing twice.
 *
 * The parameter rule ([CellHeaderState]'s doc, ADR-0239) puts a field's acts into one holder, and
 * Compose decides whether to skip the field by comparing that holder. `RawCellField` and
 * `MarkdownCellField` only keep skipping while a caller hands them acts it already owns: a holder
 * built from the caller's own parameters compares equal at every recomposition, one built around a
 * lambda the caller creates on the spot does not, and the field then recomposes whenever its parent
 * does - the cost ADR-0239 refused a holder of acts for, and the one ADR-0240 narrows.
 *
 * ```
 * val asks = CellFieldAsks(onSourceEdited = onSourceEdited, onCaretTaken = onCaretTaken)
 * assertEquals(asks, CellFieldAsks(onSourceEdited = onSourceEdited, onCaretTaken = onCaretTaken))
 * ```
 */
class CellFieldAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val edited: (String) -> Unit = { }
    val taken: () -> Unit = { }

    val first = CellFieldAsks(onSourceEdited = edited, onCaretTaken = taken)
    val second = CellFieldAsks(onSourceEdited = edited, onCaretTaken = taken)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * A markdown field is never asked to take the caret, so it omits the act; the default has to be
   * the same value on both sides or the field recomposes against itself for no reason.
   */
  @Test
  fun aCaretAskNoCallerGaveIsTheSameValueEveryTime() {
    val edited: (String) -> Unit = { }

    assertEquals(CellFieldAsks(onSourceEdited = edited), CellFieldAsks(onSourceEdited = edited))
  }

  /**
   * The failure mode, pinned: an act that captures something the caller builds while composing is
   * a new lambda at every recomposition, so the holder compares unequal and the field is reached.
   * Every caller in `main` therefore passes an act it was handed rather than one it builds.
   */
  @Test
  fun anActBuiltAroundItsOwnCaptureIsNotTheSameValue() {
    val reported = mutableListOf<String>()
    fun asks() = CellFieldAsks(onSourceEdited = { reported += it })

    assertNotEquals(asks(), asks())
  }

  /**
   * A code field is asked for seven things a markdown or raw field never is, and every one of them
   * travels in the same value: a holder that quietly dropped its gutter tap or its caret landing
   * would leave that act doing nothing, and nothing on screen would say so.
   */
  @Test
  fun theSevenAsksOnlyACodeFieldHasAreInTheOneValue() {
    val first = codeFieldAsks()
    val second = codeFieldAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
    assertNotEquals(first, CellFieldAsks(onSourceEdited = edited))
  }

  /** The nine acts one caller holds, rebuilt from the same references at each call. */
  private fun codeFieldAsks() = CellFieldAsks(
    onSourceEdited = edited,
    onGutterTap = tapped,
    onGutterLongPress = longPressed,
    onCaretLanded = landed,
    onLayoutMeasured = measured,
    completionsAt = completions,
    hoverAt = hover,
    signatureHelpAt = signature,
  )

  private val edited: (String) -> Unit = { }
  private val tapped: (Int) -> Unit = { }
  private val longPressed: (Int) -> Unit = { }
  private val landed: () -> Unit = { }
  private val measured: (TextLayoutResult) -> Unit = { }
  private val completions: suspend (String, Int) -> CompletionResult = { _, _ -> CompletionResult.NONE }
  private val hover: suspend (String, Int) -> LanguageHover? = { _, _ -> null }
  private val signature: suspend (String, Int) -> LanguageSignatureHelp? = { _, _ -> null }
}
