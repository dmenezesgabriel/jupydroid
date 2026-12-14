package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CellKind

/**
 * What the notebook's document bar is asked to do: the twelve acts on a document, as one value.
 *
 * The acts are the half of [EditorTopBar]'s twenty-two parameters that a reading cannot carry, and
 * they travel together because a caller that has to enumerate them knows the bar's whole wiring
 * (ADR-0240). [EditorTopBars] builds it once, in a `remember` keyed on the `viewModel` that owns
 * eight of them and on the three the screen hands down stable, so the bar is still skipped when the
 * notebook's state changes for another reason.
 *
 * The two panel acts are **nullable rather than no-ops**, because their presence is what puts the
 * table of contents button on the bar and the debugger's row in its overflow - so the presence is a
 * key of that `remember`, not something a remembered value could see change underneath it.
 *
 * ```
 * EditorTopBar(reading = reading, acts = DocumentBarActs(onUndo = viewModel.edits::undo))
 * ```
 */
@Immutable
data class DocumentBarActs(
  /** `notebook:undo-cell-action` - see [EditorTopBar] for why the pair is on this bar. */
  val onUndo: () -> Unit,
  /** `notebook:redo-cell-action`. */
  val onRedo: () -> Unit,
  /** `notebook:change-cell-to-{code,markdown,raw}`, from the control above. */
  val onChangeCellKind: (CellKind) -> Unit = {},
  /** `notebook:collapse-all-headings` / `expand-all-headings` - see [NotebookActionsMenu]. */
  val onSetAllHeadingsCollapsed: (Boolean) -> Unit = {},
  /** `toc:show-panel`'s pick on the overlay - jumps to the chosen heading's cell. */
  val onTableOfContentsHeadingSelected: (String) -> Unit = {},
  /**
   * `toc:show-panel` where the shell has a side area: activates its panel, and nothing else -
   * `labShell.activateById(toc.id)` (`packages/toc-extension/src/index.ts:161-172`). Null where
   * there is no side area, which is what puts the overlay up instead.
   */
  val onShowTableOfContentsPanel: (() -> Unit)? = null,
  /**
   * [DebuggerSidePanel][com.jupydroid.app.ui.shell.DebuggerSidePanel]'s own rule, for the
   * debugger's side panel. Null where there is none - [DebuggerControlBar]'s own toggle is where
   * a one-pane window reaches the call stack and variables instead.
   */
  val onShowDebuggerPanel: (() -> Unit)? = null,
  /** `documentsearch:start` - see [FindTopBar], which is what it puts up. */
  val onFind: () -> Unit = {},
  /** Asks the Space what it can convert to, and only when the picker is opened. */
  val onExportPickerOpened: () -> Unit = {},
  val onExportPickerDismissed: () -> Unit = {},
  val onExportAs: (String) -> Unit = {},
  /** A breadcrumb segment was tapped: browse that folder. `""` is the workspace root, not "no target". */
  val onGoToFolder: (String) -> Unit = {},
)
