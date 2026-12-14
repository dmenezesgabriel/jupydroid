package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.ui.ROOT_LABEL
import com.jupydroid.app.ui.ancestorCrumbsFor

/**
 * Which bar the notebook has along its top edge - one of three, never two.
 *
 * The top half of the rule [editorBottomBar] states for the bottom, and split out of
 * [EditorScreen] when detekt counted the branches: three contextual bars and their wiring is a
 * decision of its own, and the screen below it is about a document and its panes.
 *
 * **Find beats marking beats the document**, and the order is not arbitrary - each replaces the one
 * under it rather than adding to it, which is Material's contextual-bar rule and the reference's
 * too: JupyterLab's selection and search commands are never on the notebook's own toolbar. In
 * practice the states are already exclusive, since searching is asked for from the document's bar
 * and marking a run drops out of edit mode; the order is what keeps that true if they ever met.
 *
 * It takes the [viewModel] rather than twenty callbacks, which is the one place in this package
 * that does. This is the screen's own wiring lifted out whole for a file-length and complexity
 * gate; giving it a callback per control would have been a second copy of [EditorScreen]'s
 * parameter list to keep in step. Everything below it - [EditorCell] and its neighbours - still
 * takes callbacks.
 */
@Composable
internal fun EditorTopBars(
  state: EditorUiState,
  viewModel: EditorViewModel,
  tocHeadings: List<TocHeading>,
  /** How the overlay numbers what it lists - see [NotebookActionsMenu]. */
  tocNumbering: TocNumbering,
  /** `toc:show-panel` - null where the shell has no side area; see [EditorScreen]. */
  onShowTableOfContents: (() -> Unit)?,
  /** [onShowTableOfContents]'s own rule, for the debugger's side panel - see [EditorScreen]. */
  onShowDebugger: (() -> Unit)?,
  onHeadingSelected: (String) -> Unit,
  /** See [collapsibleRegionFraction] - the document's bar is the only one of the three with a region to collapse. */
  collapsibleRegion: Float,
  /** A breadcrumb segment was tapped: browse that folder. See [EditorTopBar]. */
  onGoToFolder: (String) -> Unit,
) {
  val head = state.cells.firstOrNull { it.id == state.selectedCellId }
  val searching = state.search
  when {
    searching != null -> FindTopBar(
      search = searching,
      counter = state.searchCounter(),
      // Zero unless a run is marked, which a cell's own menu can still start while this bar is up.
      markedCells = when (state.selecting) {
        true -> state.selectedCellIds.size
        false -> 0
      },
      asks = searchAsks(viewModel),
    )

    state.selecting && head != null -> SelectionTopBar(
      selectedCount = state.selectedCellIds.size,
      headCell = head,
      canPaste = state.clipboard.isNotEmpty(),
      asks = selectionAsks(viewModel, head),
    )

    // Dropped only on a window too short to afford it while a keyboard is up - see
    // [editorTopBarVisible]. On a phone in landscape the alternative is a notebook with zero
    // height, which is what this was.
    isEditorTopBarVisible(state.mode) -> DocumentTopBar(
      state = state,
      viewModel = viewModel,
      // The head cell is already resolved above for [SelectionTopBar]; the document's bar names
      // its *type*, which is the reference's `cellType` item - see [CellTypeControl].
      head = head,
      tocHeadings = tocHeadings,
      tocNumbering = tocNumbering,
      onShowTableOfContents = onShowTableOfContents,
      onShowDebugger = onShowDebugger,
      onHeadingSelected = onHeadingSelected,
      collapsibleRegion = collapsibleRegion,
      onGoToFolder = onGoToFolder,
    )
  }
}

/** [EditorTopBar] with this notebook's state on it - its own function only to keep the choice above readable. */
@Composable
private fun DocumentTopBar(
  state: EditorUiState,
  viewModel: EditorViewModel,
  /** The selection's head, whose type the bar names. Null on a notebook with no active cell. */
  head: Cell?,
  tocHeadings: List<TocHeading>,
  tocNumbering: TocNumbering,
  /** `toc:show-panel` - null where the shell has no side area; see [EditorScreen]. */
  onShowTableOfContents: (() -> Unit)?,
  /** [onShowTableOfContents]'s own rule, for the debugger's side panel - see [EditorScreen]. */
  onShowDebugger: (() -> Unit)?,
  onHeadingSelected: (String) -> Unit,
  collapsibleRegion: Float,
  onGoToFolder: (String) -> Unit,
) {
  EditorTopBar(
    canUndo = state.undoable.isNotEmpty(),
    canRedo = state.redoable.isNotEmpty(),
    onUndo = viewModel.edits::undo,
    onRedo = viewModel.edits::redo,
    activeCellKind = head?.kind,
    onChangeCellKind = { kind -> head?.let { viewModel.edits.applyTo(it.id, CellAction.ChangeKind(kind)) } },
    cellTypeOnBar = labelsFitOnActionRow(),
    onSetAllHeadingsCollapsed = viewModel.edits::setAllHeadingsCollapsed,
    tableOfContentsHeadings = tocHeadings,
    onTableOfContentsHeadingSelected = onHeadingSelected,
    tocNumbering = tocNumbering,
    onShowTableOfContentsPanel = onShowTableOfContents,
    onShowDebuggerPanel = onShowDebugger,
    collapsibleRegion = collapsibleRegion,
    // The document's own name is never a segment - it is the tab's label. See [ancestorCrumbsFor].
    crumbs = ancestorCrumbsFor(state.notebookId, ROOT_LABEL),
    onGoToFolder = onGoToFolder,
    onFind = viewModel.search::start,
    exportState = state.export,
    onExportPickerOpened = viewModel.export::pickerOpened,
    onExportPickerDismissed = viewModel.export::pickerDismissed,
    onExportAs = viewModel.export::exportAs,
    // The kernel indicator's tap is the picker's - `kernelName` calls `selectKernel`, it does
    // not open a menu (`toolbar/widget.tsx:155`). The commands [EditorBottomBars] gives
    // [NotebookBar]'s `⋮` still reach it from that side, `change-kernel`'s row included.
    kernelIndicator = {
      KernelIndicator(
        status = state.kernelStatus,
        // The name goes where the row cannot afford it and the status glyph stays - see
        // [labelsFitOnActionRow] for why the status is the half kept.
        nameShown = labelsFitOnActionRow(),
        kernelName = state.kernelDisplayName,
        onPickKernel = viewModel.kernel.picker::open,
      )
    },
  )
}

/**
 * The find bar's eleven acts as the one value it takes, built from the `viewModel` this screen
 * already holds.
 *
 * Remembered on it, because a value rebuilt at every recomposition would carry fresh bound
 * references, compare unequal against the last one and be reached every time the notebook's state
 * changes - the cost [SearchAsks]' doc records (ADR-0240).
 */
@Composable
private fun searchAsks(viewModel: EditorViewModel): SearchAsks = remember(viewModel) {
  SearchAsks(
    onQueryChanged = viewModel.search::queryChanged,
    onPrevious = viewModel.search::previous,
    onNext = viewModel.search::next,
    onClose = viewModel.search::end,
    onToggleReplaceShown = viewModel.replace::toggleShown,
    onReplaceTextChanged = viewModel.replace::textChanged,
    onTogglePreserveCase = viewModel.replace::togglePreserveCase,
    onReplace = viewModel.replace::current,
    onReplaceAll = viewModel.replace::all,
    onToggleSearchOutputs = viewModel.search::toggleOutputs,
    onToggleSearchInSelection = viewModel.search::toggleInSelection,
  )
}

/**
 * The selection bar's five acts as the one value it takes.
 *
 * The cell act reads the head's id, so the head is the remember's second key - a run whose head
 * moves is another value, and one whose count alone changed is still the same one.
 */
@Composable
private fun selectionAsks(viewModel: EditorViewModel, head: Cell): SelectionAsks = remember(viewModel, head.id) {
  SelectionAsks(
    onDeselectAll = viewModel.selection::deselectAll,
    onSelectAll = viewModel.selection::selectAll,
    onExtend = viewModel.selection::extend,
    onCellAction = { action -> viewModel.edits.applyTo(head.id, action) },
    // The run itself lets the selection go as it starts, which is `runSelected`'s own last two
    // lines - so this bar goes away and the notebook's comes back while the cells run.
    onRunMarked = { viewModel.kernel.run(RunRange.MARKED) },
  )
}
