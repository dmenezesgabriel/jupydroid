package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextLayoutResult
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageSignatureHelp

/**
 * What a cell field is asked to do: write an edit through, move the caret when a command asked for
 * it, and the seven asks only a code field has - the three language questions, a tap or a long-press
 * in its gutter, and the two reports back (the caret landed, the text was laid out).
 *
 * A field is over the five-parameter limit with its acts as parameters of their own, and the acts
 * are what makes it over: `RawCellField` was nine parameters for four values and two acts, and
 * `CodeCellField` was twenty-nine for twenty values and nine. The acts therefore travel as one
 * holder, and the values as the reading the field also takes - [CellFieldReading] for a markdown or
 * raw field, [CodeFieldReading] for a code one.
 *
 * **The caller passes acts it owns.** Compose skips a field by comparing its arguments, so this
 * holder has to compare equal at every recomposition of its caller: an act that arrives as the
 * caller's own parameter does, one the caller builds around a capture on the spot does not, and the
 * field is then reached on every parent recomposition. [CellFieldAsksTest] pins both halves, and
 * ADR-0240 records why the act holder is admissible where ADR-0239 refused one built inline. A
 * caller whose acts are only known once it has bound a cell id - `EditorCell`'s language asks - or
 * which writes a state it owns - a file editor's layout - builds the holder inside `remember`.
 *
 * **Every act but [onSourceEdited] defaults to nothing**, because each field is given only what it
 * asks for: a markdown field never moves the caret and never taps a gutter, and the spaces dialog's
 * startup script has no kernel behind it. The defaults are one value each rather than a lambda
 * built per call, so a field no caller configured still compares equal to itself.
 *
 * ```
 * CodeCellField(state, asks = CellFieldAsks(onSourceEdited = onSourceEdited, onGutterTap = onGutterTap))
 * ```
 */
@Immutable
internal data class CellFieldAsks(
  /** A keystroke's text, debounced - see `reportCellEdits`, which every field runs. */
  val onSourceEdited: (String) -> Unit,
  /** A command named this cell's field, so it takes the caret - `EditorUiState.cellTakingCaret`. */
  val onCaretTaken: () -> Unit = {},
  /** A tap in the gutter, reporting the one-based line it hit - see `Modifier.lineNumbers`. */
  val onGutterTap: (line: Int) -> Unit = NO_LINE,
  /** A long-press on an armed line's gutter - see `Modifier.lineNumbers`. */
  val onGutterLongPress: (line: Int) -> Unit = NO_LINE,
  /** Told once a definition landing was applied - clears the state's one-shot. */
  val onCaretLanded: () -> Unit = {},
  /**
   * How the text came out, for a caller that has to put a *place in it* on screen.
   *
   * The field owns this - it is what `BasicTextField` measured - and a caller that guessed instead
   * would be guessing wrong the moment a line wraps. `FileEditorScreen` reads it to scroll a search
   * match into view; everything else takes the default and never hears about layout.
   */
  val onLayoutMeasured: (TextLayoutResult) -> Unit = NO_LAYOUT,
  /** Completions at the caret - the language server's `textDocument/completion`, asked while typing. */
  val completionsAt: suspend (code: String, cursorOffset: Int) -> CompletionResult = NO_COMPLETIONS,
  /**
   * The "Symbol info" ask - `textDocument/hover` at the caret. Unlike [completionsAt]
   * it is never invoked by typing: the symbol row's menu asks, once per tap.
   */
  val hoverAt: suspend (code: String, cursorOffset: Int) -> LanguageHover? = NO_HOVER,
  /**
   * The signature-help ask - `textDocument/signatureHelp` at the caret. Like [completionsAt] it is
   * driven by typing: a `(` or `,` inside a call asks, and the card stays while the call stays open.
   */
  val signatureHelpAt: suspend (code: String, cursorOffset: Int) -> LanguageSignatureHelp? = NO_SIGNATURE_HELP,
)

/** A gutter nobody listens to: a field drawn alone has no debugger and no line to report. */
private val NO_LINE: (line: Int) -> Unit = {}

/** A field no caller reads the layout of - every caller but the file editor. */
private val NO_LAYOUT: (TextLayoutResult) -> Unit = {}

/** A cell with no kernel behind it still edits; it just has nothing to suggest. */
private val NO_COMPLETIONS: suspend (String, Int) -> CompletionResult = { _, _ -> CompletionResult.NONE }

/** A field nobody wired the ask into still edits; "Symbol info" simply stays silent on it. */
private val NO_HOVER: suspend (String, Int) -> LanguageHover? = { _, _ -> null }

/** The same for signature help - a field with no server behind it asks nothing of anyone. */
private val NO_SIGNATURE_HELP: suspend (String, Int) -> LanguageSignatureHelp? = { _, _ -> null }
