package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageSignatureHelp

/**
 * What one notebook cell is asked to do: the fifteen acts on it, as one value.
 *
 * [EditorCell] was told forty-two things, fifteen of them acts, and a holder that carried those
 * acts built at each call site would compare unequal every time (ADR-0239). This one is admissible
 * because the caller passes acts it already holds (ADR-0240): the value is built by the screen's
 * own wiring, from the view model's parts, so a cell whose reading has not changed is still
 * skipped.
 *
 * **The cell id is an argument, not a capture.** One value serves every cell of the list - the
 * caller holds no cell - and each cell binds its own id where it already binds its language asks,
 * in the `remember` [EditorCell] keeps for `CellFieldAsks`. That is also what lets the list take
 * this value as a parameter rather than build one per cell.
 *
 * **The five acts a list may leave unwired default to one value each**, not to a lambda built per
 * call, so a holder nobody configured still compares equal to itself ([CellFieldAsks]'s rule).
 *
 * ```
 * EditorCell(reading = reading, asks = EditorCellAsks(onRunCell = runCell, onStop = stopCell, …))
 * ```
 */
@Immutable
internal data class EditorCellAsks(
  /** `notebook:run-cell` - a code cell reaches the kernel, a markdown cell renders. */
  val onRunCell: (Cell) -> Unit,
  /** `notebook:interrupt-kernel`, for the cell that is running. */
  val onStop: () -> Unit,
  /** A cell's `input()` prompt answered: `(cellId, answer)`. */
  val onAnswerInput: (cellId: String, answer: String) -> Unit,
  /** A keystroke's text, debounced - `(cellId, source)` - see `reportCellEdits` every field runs. */
  val onEditCell: (cellId: String, source: String) -> Unit,
  /** A tap in a cell's gutter, reporting the one-based line it hit. */
  val onToggleBreakpoint: (cellId: String, line: Int) -> Unit,
  /**
   * A long-press on an armed line's gutter. It opens the condition dialog the list owns rather
   * than setting the breakpoint, so the list - which holds that dialog's state - answers it. The
   * screen's holder leaves this at its default and [EditorContent] replaces it with the handler it
   * remembers, which is why the default has to be one value.
   */
  val onGutterLongPress: (cellId: String, line: Int) -> Unit = NO_GUTTER_LONG_PRESS,
  /** Completions at the caret - the language server keeps one document per cell. */
  val completionsAt: suspend (cellId: String, code: String, cursorOffset: Int) -> CompletionResult,
  /** The "Symbol info" ask - never invoked by typing; the symbol row's menu asks once per tap. */
  val hoverAt: suspend (cellId: String, code: String, cursorOffset: Int) -> LanguageHover? = NO_HOVER,
  /** The signature-help ask, driven by typing like [completionsAt]. */
  val signatureHelpAt: suspend (
    cellId: String,
    code: String,
    cursorOffset: Int,
  ) -> LanguageSignatureHelp? = NO_SIGNATURE_HELP,
  /** A cell action no surface answered itself, with the text this cell's field held at the tap. */
  val onCellAction: (cellId: String, action: CellAction, text: CellEditorText) -> Unit,
  /** The cell's input area gained or lost focus - see [CellSourceArea]. */
  val onCellFocusChanged: (cellId: String, focused: Boolean) -> Unit,
  /** The header's tick, which is how a run of cells is marked - see [CellMark]. */
  val onToggleSelected: (cellId: String) -> Unit,
  /** The rendered markdown was tapped, so its editor opens - see [MarkdownEditing]. */
  val onMarkdownEditRequested: (cellId: String) -> Unit,
  /** Told once a definition landing was applied - clears the state's one-shot. */
  val onCaretLanded: () -> Unit = NOTHING,
  /** Told once a caret-asked field took the caret - `NotebookCellEdits.caretTaken` wired through. */
  val onCaretTaken: () -> Unit = NOTHING,
)

/** An act nobody wired, as one value so two holders that both omit it compare equal. */
private val NOTHING: () -> Unit = {}

/**
 * The long-press the screen cannot wire, for that same reason: only the list that draws the
 * condition dialog can answer it.
 */
private val NO_GUTTER_LONG_PRESS: (String, Int) -> Unit = { _, _ -> }

/** A cell with no kernel behind it still edits; "Symbol info" simply stays silent on it. */
private val NO_HOVER: suspend (String, String, Int) -> LanguageHover? = { _, _, _ -> null }

/** The same for signature help - a cell with no server behind it asks nothing of anyone. */
private val NO_SIGNATURE_HELP: suspend (String, String, Int) -> LanguageSignatureHelp? = { _, _, _ -> null }
