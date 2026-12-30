package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Breakpoint
import com.jupydroid.app.domain.model.EditorSettings

/**
 * What one cell of the notebook draws by: its header and output readings, and the rest the cell,
 * its fields and its chrome are told, as one value.
 *
 * [EditorCell] was told forty-two things - twenty-six values, fifteen acts and its frame's
 * modifier - and the values are one thing: one cell, read once (ADR-0245). Two of them already had
 * a holder of their own, [CellHeaderState] and [CellOutputsState], and they ride inside this one
 * whole: a cell's header and its output area are what the cell *is*, not two more things beside
 * it.
 *
 * **Values only**, so two readings built from one cell compare equal and a cell whose document has
 * not changed is skipped - [CellHeaderState]'s own promise. The one member that is not plain data
 * is [cellInput]: it is the screen's own `remember`ed [FocusedCellInput], carried as the instance
 * the screen holds, for [EditorBottomReading.input]'s reason - a fresh one per reading would make
 * every reading unequal, which is why it has no default here.
 *
 * ```
 * EditorCell(reading = EditorCellReading(header = CellHeaderState(cell = cell), cellInput = input), asks = …)
 * ```
 */
@Immutable
internal data class EditorCellReading(
  /** The header's own reading: the cell, where its run got to, its tick, what it may offer. */
  val header: CellHeaderState,
  /** What the output area draws, including what the run is waiting on - [CellOutputsState]. */
  val outputs: CellOutputsState = CellOutputsState(),
  /**
   * Which rewrite of the source this cell's field has adopted - see [adoptRewrittenSource]. Here
   * rather than inside the field because a change of kind composes a different field over the one
   * state, and a counter seeded per field would start already up to date.
   */
  val sourceRevision: Int = 0,
  /** Whether this is the active cell - the stripe, the header's controls and the focus rules. */
  val selected: Boolean = false,
  /** How many cells a marked run holds, which the menu's own rows act on - see [CellMark]. */
  val markedCount: Int = 0,
  /**
   * Whether the cell draws the multi-selection tint. `jp-mod-multiSelected` is added only once the
   * run holds more than one, and only to the cells in it
   * (`packages/notebook/src/widget.ts:2763-2765`).
   */
  val tinted: Boolean = false,
  /** Command or edit mode - [cellIsBeingEdited] and [cellStripe] both read it. */
  val mode: CellMode = CellMode.COMMAND,
  /** Whether this markdown cell is drawn rather than edited - see [MarkdownEditing]. */
  val markdownRendered: Boolean = false,
  /** Whether a tap asked this markdown cell's editor for the caret - `markdownTakingCaret`. */
  val markdownTakesCaret: Boolean = false,
  /** How many cells this heading is hiding, or 0 when it is hiding none - see [HiddenCellsRow]. */
  val hiddenBelow: Int = 0,
  /** The editor preferences all three kinds draw with - see [EditorContent]. */
  val settings: EditorSettings = EditorSettings(),
  /** Breakpoints set on this cell, by line - code cells only. See [NotebookDebugger]. */
  val breakpoints: List<Breakpoint> = emptyList(),
  /** The language server's diagnostics on this cell, by line - code cells only. */
  val diagnostics: List<CellDiagnostic> = emptyList(),
  /** Where the kernel is paused in this cell, one-based, or null - code cells only. */
  val stoppedLine: Int? = null,
  /** `toc:display-numbering`'s answer for this cell's heading, or `""` - see [MarkdownCell]. */
  val headingPrefix: String = "",
  /** What the find bar found in this cell's **source** - see [CellSearchHighlight]. */
  val search: CellSearchHighlight = CellSearchHighlight.NONE,
  /**
   * The focused cell's field, which the symbol row types into - the screen's one `remember`ed
   * instance, not a fresh one per cell.
   */
  val cellInput: FocusedCellInput,
  /**
   * A definition jump waiting to be taken, or null - `EditorUiState.caretLanding` already filtered
   * to this cell, so it is non-null only where the jump lands. [CodeCellField] applies the caret
   * and the flash, then [EditorCellAsks.onCaretLanded] clears the state's one-shot.
   */
  val caretLanding: DefinitionTarget? = null,
  /** Whether a command asked this cell's field to take the caret - code and raw cells only. */
  val takesCaret: Boolean = false,
)
