package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What a cell field is asked to do: write an edit through, and move the caret when a command asked
 * for it.
 *
 * A field is over the five-parameter limit with its acts as parameters of their own, and the acts
 * are what makes it over: `RawCellField` was nine parameters for four values and two acts. The acts
 * therefore travel as one holder, and the values as the [CellFieldReading] the field also reads -
 * the two arguments [MarkdownCellField] and [RawCellField] now share.
 *
 * **The caller passes acts it owns.** Compose skips a field by comparing its arguments, so this
 * holder has to compare equal at every recomposition of its caller: an act that arrives as the
 * caller's own parameter does, one the caller builds around a capture on the spot does not, and the
 * field is then reached on every parent recomposition. [CellFieldAsksTest] pins both halves, and
 * ADR-0240 records why the act holder is admissible where ADR-0239 refused one built inline.
 *
 * [onCaretTaken] defaults to nothing because a markdown field is never asked for the caret: it only
 * appears in answer to a tap, and takes it itself. The default is one value for every caller, so a
 * markdown cell compares equal too.
 *
 * ```
 * RawCellField(state, asks = CellFieldAsks(onSourceEdited = onSourceEdited, onCaretTaken = onCaretTaken))
 * ```
 */
@Immutable
internal data class CellFieldAsks(
  /** A keystroke's text, debounced - see `reportCellEdits`, which every field runs. */
  val onSourceEdited: (String) -> Unit,
  /** A command named this cell's field, so it takes the caret - `EditorUiState.cellTakingCaret`. */
  val onCaretTaken: () -> Unit = {},
)
