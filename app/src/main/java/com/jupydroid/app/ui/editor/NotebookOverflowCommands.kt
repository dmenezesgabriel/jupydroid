package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CellKind

/**
 * Everything [NotebookActionsMenu] asks of a notebook: the four things it draws with and the eight
 * acts on a document's View and File commands, in one value.
 *
 * The menu held these as twelve parameters, which is a signature nobody reads and a caller that has
 * to know each row. One value by the parameter rule ([CellHeaderState]'s doc, ADR-0239) - and by
 * ADR-0240's narrowing, which is what lets the acts travel in it: every act here is one the bar was
 * already handed as its own parameter, so a value built from them compares equal at every
 * recomposition and Compose still skips the menu. A caller that has to wrap one builds this inside
 * `remember`; no caller in `main` does.
 *
 * The values are the readings a row chooses by rather than the row's own state: a menu that owns
 * none of the pickers it opens is what keeps four `remember`s in the menu and every decision in
 * the bar above it.
 *
 * ```
 * NotebookActionsMenu(NotebookOverflowCommands(exportState = state.export, onExportAs = …))
 * ```
 */
@Immutable
internal data class NotebookOverflowCommands(
  /** `notebook:export-to-format` - what the picker is doing; see [NotebookExport]. */
  val exportState: ExportState = ExportState(),
  /** `toc:show-panel`'s content - every heading in the notebook; see [TableOfContentsPanel]. */
  val tableOfContentsHeadings: List<TocHeading> = emptyList(),
  /**
   * How the overlay numbers what it lists - read-only here, because the toggles that set it live
   * in `SettingsScreen`; this menu only ever displayed them, through [TableOfContentsPanel].
   */
  val tocNumbering: TocNumbering = TocNumbering(),
  /**
   * The active cell's type, where the bar has no room to name it itself - see [labelsFitOnActionRow].
   *
   * Null where the bar carries it, and null where there is no active cell: a `ReactiveToolbar`
   * moves an item into its popup, it does not copy it there.
   */
  val cellTypeInMenu: CellKind? = null,
  /** Ask the Space what it can convert to. Called when the picker opens, never before. */
  val onExportPickerOpened: () -> Unit = {},
  val onExportPickerDismissed: () -> Unit = {},
  val onExportAs: (String) -> Unit = {},
  val onSetAllHeadingsCollapsed: (Boolean) -> Unit = {},
  val onTableOfContentsHeadingSelected: (String) -> Unit = {},
  /** `toc:show-panel` where the shell has a side area - see [EditorTopBar]. Null where it has none. */
  val onShowTableOfContentsPanel: (() -> Unit)? = null,
  /**
   * [DebuggerSidePanel][com.jupydroid.app.ui.shell.DebuggerSidePanel]'s own rule, for the
   * debugger's side panel. Null where there is none - [DebuggerControlBar]'s own toggle is where
   * a one-pane window reaches the call stack and variables instead, since it is that bar and not
   * this menu that a paused kernel actually surfaces.
   */
  val onShowDebuggerPanel: (() -> Unit)? = null,
  /** `notebook:change-cell-to-{code,markdown,raw}`, from the cell-type row. */
  val onChangeCellKind: (CellKind) -> Unit = {},
)
