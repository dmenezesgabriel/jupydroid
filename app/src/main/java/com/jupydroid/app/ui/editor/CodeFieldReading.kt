package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Breakpoint
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.syntax.SyntaxHighlighter

/**
 * What one code field is told besides its text: the settings it draws with, what the find bar found
 * in it, the language server's marks on it, the caret ask, and the name a screen reader calls it.
 * What it is asked to *do* is [CellFieldAsks], the other half of the pair every field takes.
 *
 * Twelve values, and every one of them was enumerated at the caller of each field: the notebook's
 * cells, the console's prompt, the file editor and the spaces dialog's startup script each repeated
 * the same list with their own answer. Read as one value, a caller says what it is drawing once and
 * the field decides what it needs - the six settings scalars travel inside the [EditorSettings] the
 * caller already holds rather than as six arguments (ADR-0239).
 *
 * **Values only**, so two readings built from one field compare equal and a field whose cell has not
 * changed is skipped - the promise [CellHeaderState]'s own doc records (ADR-0239). The two members
 * that are not plain data are nullable on purpose: [highlighter] and [typing] default to null and
 * the field resolves null to its own `remember`ed instance, because a holder built at the call site
 * cannot carry a remembered default and a fresh one would make every reading unequal.
 *
 * The text is not here: a field owns one `TextFieldState` however it is being shown, and that state
 * is the caller's argument rather than a reading, for the reason [CodeCellField]'s doc gives.
 *
 * ```
 * CodeCellField(state, asks = CellFieldAsks(onSourceEdited), reading = CodeFieldReading(settings = settings))
 * ```
 */
@Immutable
internal data class CodeFieldReading(
  /**
   * The app-wide editor preferences - the six a field draws with (line numbers, font size, wrap,
   * completions, brackets, indent) travel inside this one object rather than as six parameters.
   */
  val settings: EditorSettings = EditorSettings(),
  /** What the find bar found in this cell's source - see [CellSearchHighlight]. */
  val search: CellSearchHighlight = CellSearchHighlight.NONE,
  /**
   * Whether a command asked this cell's field to take the caret - `EditorUiState.cellTakingCaret`
   * filtered to this cell. Defaults to false, so a field nobody asked for leaves the caret where it
   * is.
   */
  val takesCaret: Boolean = false,
  /**
   * What a screen reader calls this field. It sits on the node that takes the text, so one string is
   * both what is spoken and what a flow addresses; a caller that knows what the field edits says so
   * (ADR-0143).
   */
  val fieldName: String = CODE_EDITOR_NAME,
  /**
   * The "Symbol info" request count - bumped by the surface that owns the menu, so one ask is one
   * number rather than a boolean a second tap could not flip back. `0` is "never asked".
   */
  val symbolAsk: Int = 0,
  /** Null where no symbol row is on screen, which is every test that drives a field alone. */
  val input: FocusedCellInput? = null,
  /** Breakpoints set on this cell, by line - see [NotebookDebugger]. Code cells only. */
  val breakpoints: List<Breakpoint> = emptyList(),
  /** The language server's diagnostics on this cell, by line - see [NotebookDiagnostics]. */
  val diagnostics: List<CellDiagnostic> = emptyList(),
  /** Where the kernel is paused in this cell, one-based, or null - see [Modifier.lineNumbers]. */
  val stoppedLine: Int? = null,
  /**
   * A definition jump waiting to be taken, or null - `EditorUiState.caretLanding` filtered to
   * this cell. VS Code's `_openReference` (`goToCommands.ts`): the caret takes the range's
   * start, the field takes focus, and the target range flashes for a beat (`symbolHighlight`,
   * 350 ms), so the jumped-to name is picked out of the line it landed in.
   */
  val caretLanding: DefinitionTarget? = null,
  /**
   * The syntax the field colours with, or null for the notebook's own `IPythonSyntax`.
   *
   * A non-notebook caller says what it edits: the file editor takes the file's own highlighter and
   * the startup script shell syntax. Resolved inside the field when null, so the reading stays one
   * value for every notebook cell.
   */
  val highlighter: SyntaxHighlighter? = null,
  /**
   * The typing rules the field applies - the indent and bracket edits - or null for the settings'
   * own (`PythonTypingRules`). The startup script passes [NO_TYPING]: shell needs no rules.
   */
  val typing: InputTransformation? = null,
)
