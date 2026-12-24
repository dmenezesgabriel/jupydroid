package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jupydroid.app.domain.port.LanguageHover

/**
 * What a cell's field shows over its own text: the four cards, and the field's own layout they
 * anchor on.
 *
 * One value rather than nine parameters, on `CellHeaderState`'s rule (ADR-0239): the field is the
 * only caller, and it was enumerating the same list for every card - where the text sits, where the
 * gutter ends, what was tapped, what the kernel offered, what was already answered - so the cards
 * now take one reading and decide among themselves which of it they need.
 *
 * **Values only**, so two readings built from one field compare equal and a card layer whose text
 * has not changed is skipped. The three things the cards *do* - settle an answer, dismiss the
 * finding's card, dismiss the hover - stay parameters.
 *
 * ```
 * CellPopups(state = state, reading = CellPopupReading(layout = layout, gutter = gutter), onSettled = { … })
 * ```
 */
@Immutable
internal data class CellPopupReading(
  /**
   * The field's latest layout, or null before it has laid out once. Every card is placed against
   * a caret or a line rect in these coordinates, so none can be drawn without it.
   */
  val layout: TextLayoutResult? = null,
  /** Where the gutter ends, which is where the code's own left edge starts - see `gutterWidth`. */
  val gutter: Dp = 0.dp,
  /** The language server's diagnostics on this cell, by line - the finding card lists one line of them. */
  val diagnostics: List<CellDiagnostic> = emptyList(),
  /**
   * The line whose squiggle was tapped, or null. Read as derived visibility rather than stored:
   * a republish that leaves the line with no findings shows nothing, and the card goes on its own.
   */
  val detailLine: Int? = null,
  /** What the kernel offered for the code under the caret, or null while it offers nothing. */
  val completions: CellCompletions? = null,
  /**
   * The code a card was already answered for. The list is not re-offered for it, so accepting or
   * dismissing an offer does not immediately put the same list back over the word it produced -
   * `CompletionPopupSettledTest` reads that.
   */
  val settled: String? = null,
  /** The last "Symbol info" answer, or null on a miss - never the previous symbol's answer. */
  val hover: LanguageHover? = null,
  /** The signature help the call under the caret has open, or null outside one. */
  val signatureHelp: CellSignatureHelp? = null,
)
