package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.EditorSettings

/**
 * What one cell's editor is told besides its text: the settings it draws with, what the find bar
 * found in it, whether it is the cell being typed into, and whether a command asked it for the
 * caret. What it is asked to *do* is [CellFieldAsks], the other half of the pair every field takes.
 *
 * Four values, and every one of them was enumerated at the caller of each field: the notebook's
 * cells, the console's prompt and the file editor each repeated the same list with their own
 * answer. Read as one value, the caller says which cell it is drawing once and the field decides
 * what it needs.
 *
 * **Values only**, so two readings built from one cell compare equal and a field whose cell has not
 * changed is skipped - the promise [CellHeaderState]'s own doc records (ADR-0239). The text is not
 * here: a cell owns one `TextFieldState` however it is being shown, and that state is the caller's
 * argument rather than a reading, for the reason [CodeCellField]'s doc gives.
 *
 * ```
 * MarkdownCellField(state = field, asks = CellFieldAsks(onSourceEdited), reading = CellFieldReading(settings))
 * ```
 */
@Immutable
internal data class CellFieldReading(
  /**
   * The app-wide editor preferences - the six a field draws with (line numbers, font size, wrap,
   * completions, brackets, indent) travel inside this one object rather than as six parameters.
   */
  val settings: EditorSettings = EditorSettings(),
  /** What the find bar found in this cell's source - see [CellSearchHighlight]. */
  val search: CellSearchHighlight = CellSearchHighlight.NONE,
  /** Whether this is the cell the caret is in - see [cellIsBeingEdited] and [cellEditorBox]. */
  val editing: Boolean = false,
  /**
   * Whether a command asked this cell's editor to take the caret - `EditorUiState.cellTakingCaret`
   * or `markdownTakingCaret` filtered to this cell. Defaults to false, so a field nobody asked for
   * leaves the caret where it is.
   */
  val takesCaret: Boolean = false,
)
