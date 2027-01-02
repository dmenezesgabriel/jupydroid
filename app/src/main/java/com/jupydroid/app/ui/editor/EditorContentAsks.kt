package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CellKind

/**
 * What the notebook's cell list is asked: the fourteen acts it hands each cell, as the screen's
 * [EditorCellAsks], and the four it answers itself.
 *
 * [EditorContent] was told eighteen acts beside its seven values. The cell acts travel as the one
 * value the list gives every cell; the four here are the list's own - the frame's focus report, the
 * condition a long-press on an armed line asks for, a hardware chord, and an appended cell - and
 * they ride together because a caller would otherwise hand over five arguments for what is one
 * question of one surface (ADR-0245, ADR-0246).
 *
 * **Values only, and built from acts the caller already holds**, which is what lets the list be
 * skipped: [editorContentAsks] wires it to the [EditorViewModel] the screen owns, and every act in
 * it is a reference that compares structurally, so two wirings of one view model are one value.
 *
 * ```
 * EditorContent(reading = reading, asks = editorContentAsks(viewModel, onNotebookChord, onAddCell))
 * ```
 */
@Immutable
internal data class EditorContentAsks(
  /** The acts every cell of the list is handed, including the long-press the list replaces. */
  val cells: EditorCellAsks,
  /** The frame's `_evtFocusIn` report - routed to `NotebookCellSelection.activate`. */
  val onCellFrameFocused: (String) -> Unit,
  /** A long-press on an armed line's gutter, confirmed through [BreakpointConditionDialog]. */
  val onSetCondition: (cellId: String, line: Int, condition: String?) -> Unit,
  /**
   * A hardware key chord resolved to a notebook command - see [notebookChord]. Wired once on the
   * list rather than per cell, which is where a focused field's key events surface on their way up:
   * the list's `onPreviewKeyEvent` runs before the editor's own Enter handling, so a claimed chord
   * never reaches the field that would have made it a newline.
   */
  val onNotebookChord: (NotebookChordIntent) -> Unit,
  /** A tap on the footer's "Code" or "Markdown", reporting the kind to append - see [AddCellFooter]. */
  val onAddCell: (CellKind) -> Unit,
)

/**
 * The one notebook list's asks, wired to the [viewModel] that owns sixteen of them.
 *
 * The two the screen decides are parameters rather than read off the view model: a chord is
 * answered above the editor when it names the shell's own dialog, and an appended cell is scrolled
 * into view by the list state the screen holds - see [EditorScreen].
 *
 * ```
 * EditorContent(reading = reading, asks = editorContentAsks(viewModel, answerNotebookChord, appendCell))
 * ```
 */
internal fun editorContentAsks(
  viewModel: EditorViewModel,
  onNotebookChord: (NotebookChordIntent) -> Unit,
  onAddCell: (CellKind) -> Unit,
): EditorContentAsks = EditorContentAsks(
  cells = editorCellAsks(viewModel),
  onCellFrameFocused = viewModel.selection::activate,
  onSetCondition = viewModel.debugger::setCondition,
  onNotebookChord = onNotebookChord,
  onAddCell = onAddCell,
)

/**
 * The acts every cell of the list is handed, wired to the [viewModel] and the four parts of it that
 * own them.
 *
 * The gutter's long-press is the one left out: it opens the condition dialog [EditorContent] draws
 * and holds the state of, so the list binds it there ([EditorCellAsks]'s default is the value it
 * replaces).
 *
 * ```
 * EditorContent(reading = reading, asks = editorContentAsks(viewModel, …))
 * ```
 */
internal fun editorCellAsks(viewModel: EditorViewModel): EditorCellAsks {
  val kernel = viewModel.kernel
  val languageAsks = kernel.asks
  return EditorCellAsks(
    onRunCell = kernel::runCell,
    onStop = kernel::stopRunningCell,
    onAnswerInput = kernel::answerInput,
    onEditCell = viewModel::editCell,
    onToggleBreakpoint = viewModel.debugger::toggle,
    completionsAt = languageAsks::completionsAt,
    hoverAt = languageAsks::hoverAt,
    signatureHelpAt = languageAsks::signatureHelpAt,
    onCellAction = viewModel::cellAction,
    onCellFocusChanged = viewModel::cellFocusChanged,
    onToggleSelected = viewModel.selection::extendTo,
    onMarkdownEditRequested = viewModel::markdownEditRequested,
    onCaretLanded = viewModel.edits::caretLanded,
    onCaretTaken = viewModel.edits::caretTaken,
  )
}
