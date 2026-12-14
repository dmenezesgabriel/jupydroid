package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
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
 * parameter list to keep in step. What the shell offers the bars it cannot derive is one value,
 * [DocumentBarSurroundings]; what the document's bar reads and acts on are the pair
 * [DocumentBarReading] and [DocumentBarActs].
 */
@Composable
internal fun EditorTopBars(state: EditorUiState, viewModel: EditorViewModel, surroundings: DocumentBarSurroundings) {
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
    isEditorTopBarVisible(state.mode) -> EditorTopBar(
      reading = documentBarReading(state, head, surroundings),
      acts = documentBarActs(viewModel, head, surroundings),
      kernelIndicator = { documentBarKernelIndicator(state, viewModel) },
    )
  }
}

/**
 * [EditorTopBar]'s readings for this notebook - its own function only to keep the choice above
 * readable.
 *
 * The head cell is already resolved above for [SelectionTopBar]; the document's bar names its
 * *type*, which is the reference's `cellType` item - see [CellTypeControl].
 */
@Composable
private fun documentBarReading(
  state: EditorUiState,
  head: Cell?,
  surroundings: DocumentBarSurroundings,
): DocumentBarReading = DocumentBarReading(
  canUndo = state.undoable.isNotEmpty(),
  canRedo = state.redoable.isNotEmpty(),
  activeCellKind = head?.kind,
  cellTypeOnBar = labelsFitOnActionRow(),
  tableOfContentsHeadings = surroundings.tableOfContentsHeadings,
  tocNumbering = surroundings.tocNumbering,
  exportState = state.export,
  collapsibleRegion = surroundings.collapsibleRegion,
  // The document's own name is never a segment - it is the tab's label. See [ancestorCrumbsFor].
  crumbs = ancestorCrumbsFor(state.notebookId, ROOT_LABEL),
)

/**
 * [EditorTopBar]'s twelve acts as the one value it takes, built from the `viewModel` this screen
 * already holds.
 *
 * Remembered on it, and on the three acts the screen hands down stable, because a value rebuilt at
 * every recomposition would carry fresh bound references, compare unequal against the last one and
 * be reached every time the notebook's state changes - the cost [SearchAsks]' doc records
 * (ADR-0240). The two panel acts are keys as well: their *presence* decides whether the table of
 * contents button and the debugger's row exist, and a remembered value cannot see that flip.
 *
 * **[DocumentBarSurroundings.onHeadingSelected] is read instead of keyed.** [EditorScreen] rebuilds
 * it on every recomposition, since it closes over the list it scrolls, so keying would rebuild this
 * value as often - and the bar would never be skipped.
 */
@Composable
private fun documentBarActs(
  viewModel: EditorViewModel,
  head: Cell?,
  surroundings: DocumentBarSurroundings,
): DocumentBarActs {
  val headingSelected by rememberUpdatedState(surroundings.onHeadingSelected)
  return remember(
    viewModel,
    head?.id,
    surroundings.onShowTableOfContents,
    surroundings.onShowDebugger,
    surroundings.onGoToFolder,
  ) {
    DocumentBarActs(
      onUndo = viewModel.edits::undo,
      onRedo = viewModel.edits::redo,
      onChangeCellKind = { kind -> retypeHeadCell(viewModel, head, kind) },
      onSetAllHeadingsCollapsed = viewModel.edits::setAllHeadingsCollapsed,
      onTableOfContentsHeadingSelected = { headingSelected(it) },
      onShowTableOfContentsPanel = surroundings.onShowTableOfContents,
      onShowDebuggerPanel = surroundings.onShowDebugger,
      onFind = viewModel.search::start,
      onExportPickerOpened = viewModel.export::pickerOpened,
      onExportPickerDismissed = viewModel.export::pickerDismissed,
      onExportAs = viewModel.export::exportAs,
      onGoToFolder = surroundings.onGoToFolder,
    )
  }
}

/**
 * One cell operation on the head cell - a type change, from the document bar's control or its
 * overflow row.
 *
 * Held out of [documentBarActs] because the act is bound to a nullable head there, and the `let`
 * that guards it inside that `remember`'s lambda nests three deep where detekt allows two.
 */
private fun retypeHeadCell(viewModel: EditorViewModel, head: Cell?, kind: CellKind) {
  head?.let { viewModel.edits.applyTo(it.id, CellAction.ChangeKind(kind)) }
}

/**
 * The document bar's kernel indicator - the slot [EditorTopBar] fills.
 *
 * It is a slot rather than a dozen parameters because what the control opens is [KernelMenu], and
 * that menu needs every kernel callback the bottom bar already takes; passed as content, the bar
 * gains one parameter and still decides the one thing that is its business: *where* the indicator
 * sits.
 */
@Composable
private fun documentBarKernelIndicator(state: EditorUiState, viewModel: EditorViewModel) {
  KernelIndicator(
    status = state.kernelStatus,
    // The name goes where the row cannot afford it and the status glyph stays - see
    // [labelsFitOnActionRow] for why the status is the half kept.
    nameShown = labelsFitOnActionRow(),
    kernelName = state.kernelDisplayName,
    onPickKernel = viewModel.kernel.picker::open,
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
