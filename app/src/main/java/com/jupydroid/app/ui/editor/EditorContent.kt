package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageSignatureHelp

/**
 * The notebook's own cell list, split out of [EditorScreen] for the same reason
 * [EditorTopBars]/[EditorBottomBars] were: a file-length gate, not a change in responsibility -
 * this is still [EditorScreen]'s own body, drawn by the `Scaffold` slot that used to hold it
 * inline.
 */
@Composable
internal fun EditorContent(
  state: EditorUiState,
  onRunCell: (Cell) -> Unit,
  onStopCell: () -> Unit,
  /** `(cellId, answer)` - a cell's prompt field submitted. */
  onAnswerInput: (String, String) -> Unit,
  onEditCell: (String, String) -> Unit,
  /** A tap in a cell's gutter, reporting which cell and which one-based line it hit. */
  onToggleBreakpoint: (String, Int) -> Unit,
  /** A long-press on an armed line's gutter, confirmed through [BreakpointConditionDialog]. */
  onSetCondition: (cellId: String, line: Int, condition: String?) -> Unit,
  /** `(cellId, code, cursorOffset)` - the cell keys the language server's document. */
  completionsAt: suspend (cellId: String, code: String, cursorOffset: Int) -> CompletionResult,
  /** `(cellId, code, cursorOffset)` - the "Symbol info" ask - see [EditorCell]. */
  hoverAt: suspend (cellId: String, code: String, cursorOffset: Int) -> LanguageHover?,
  /** `(cellId, code, cursorOffset)` - the signature-help ask - see [EditorCell]. */
  signatureHelpAt: suspend (cellId: String, code: String, cursorOffset: Int) -> LanguageSignatureHelp?,
  onCellAction: (String, CellAction, CellEditorText) -> Unit,
  onCellFocusChanged: (String, Boolean) -> Unit,
  onToggleSelected: (String) -> Unit,
  onMarkdownEditRequested: (String) -> Unit,
  cellInput: FocusedCellInput,
  /**
   * The editor preferences every cell draws with - one object rather than the five booleans it used
   * to be split into, because the cells already hold it and the reading they hand their fields
   * carries it whole (see [CellFieldReading]).
   */
  settings: EditorSettings,
  /** `toc:display-numbering` / `toc:display-h1-numbering` - see [MarkdownCell]. */
  tocNumbering: TocNumbering,
  /** Every heading in the notebook, numbered as one document - see [tableOfContentsHeadings]. */
  tocHeadings: List<TocHeading>,
  /** Hoisted so the table of contents' click-to-jump drives the same list a tap does. */
  listState: LazyListState,
  /**
   * The one [FocusRequester] the head cell's frame attaches - hoisted for the same reason
   * [listState] is: `enter-command-mode` and the focus-following effect are asked of it from
   * here and from [EditorScreen]'s BackHandler, and a requester a caller cannot reach is one it
   * cannot aim.
   */
  headFocus: FocusRequester,
  /** The frame's `_evtFocusIn` report - routed to `NotebookCellSelection.activate`. */
  onCellFrameFocused: (String) -> Unit,
  /** Told once a landing field took its caret - `NotebookCellEdits.caretLanded` wired through. */
  onCaretLanded: () -> Unit,
  /** Told once a caret-asked field took it - `NotebookCellEdits.caretTaken` wired through. */
  onCaretTaken: () -> Unit,
  /**
   * A hardware key chord resolved to a notebook command - see [notebookChord]. Wired once on the
   * list rather than per cell, which is where a focused field's key events surface on their way
   * up: `onPreviewKeyEvent` runs before the editor's own Enter handling, so a claimed chord never
   * reaches the field that would have made it a newline.
   */
  onNotebookChord: (NotebookChordIntent) -> Unit,
  /** A tap on the footer's "Code" or "Markdown", reporting the kind to append - see [AddCellFooter]. */
  onAddCell: (CellKind) -> Unit,
  modifier: Modifier = Modifier,
) {
  // Which cell/line's condition is being edited, or null while the dialog is closed - ephemeral
  // UI state, not something `EditorUiState` itself needs to carry: nothing outside this composable
  // reads it, the same reason `settled`/`tocOpen`-shaped flags in this file's siblings stay local.
  var conditionPrompt by remember { mutableStateOf<Pair<String, Int>?>(null) }
  // Drawn before the body is chosen, so the question survives every state the document can be in:
  // a prompt is only ever opened from a composed cell, and a re-read that fails while it is up
  // must not take the question away with the cells.
  conditionPrompt?.let { (cellId, line) ->
    val existing = state.breakpointsByCellId[cellId]?.firstOrNull { it.line == line }?.condition
    BreakpointConditionDialog(
      currentCondition = existing,
      onConfirm = { condition ->
        onSetCondition(cellId, line, condition)
        conditionPrompt = null
      },
      onDismiss = { conditionPrompt = null },
    )
  }
  val failure = state.error
  if (failure != null) {
    ErrorMessage(message = failure, modifier = modifier)
    return
  }
  if (!state.loaded) {
    EmptyMessage("Loading…", modifier)
    return
  }
  // No empty branch: a loaded notebook always has at least one cell, given one by
  // toEditorUiState if the file had none. A "No cells yet" message would advertise a state
  // that cannot happen, and used to be a dead end when it did.
  // Computed once for the whole list rather than per cell: `selectedCellIds` walks the cells
  // to find both ends, and asking it inside the item lambda would make drawing the notebook
  // quadratic in its length.
  val marked = state.selectedCellIds.toSet()
  // Walks the whole notebook, so it is computed once for the list rather than per item -
  // asking inside the item lambda would make drawing a notebook quadratic in its length.
  val onScreen = state.cellsOnScreen
  // Numbered once for the whole notebook rather than per cell, for the reason the two above
  // are: the numbers are the *document's* - one running counter over every heading - so asking
  // inside the item lambda would be both wrong and quadratic. Keyed by cell, so a heading a
  // code cell printed is counted but leaves no prefix for a markdown cell to draw.
  val headingPrefixes = tocHeadings.map { it.cellId }.zip(tocHeadings.tocPrefixes(tocNumbering)).toMap()
  // The `.jp-Cell:focus` selector as a flag: whether the head cell's frame itself owns focus,
  // rather than one of its descendants - a `⋮` focused inside it also surfaces chord events
  // here, and upstream's `Enter` binding means the frame alone (`tracker.json:447`).
  var frameOwnsFocus by remember { mutableStateOf(false) }
  // `focusActiveCell`'s precondition as the one function: `requestFocus` throws on a requester
  // nothing has attached, so the ask stands down on a head the list has not composed.
  val requestHeadFocus = {
    if (listState.composesCell(state.selectedCellId)) headFocus.requestFocus()
  }
  // The remembered halves of the key dispatch - see [NotebookKeyState].
  val keyState = remember { NotebookKeyState() }
  // `focusActiveCell` (`packages/notebook/src/actions.tsx:2585`): the head moves and focus
  // follows it, so command mode's keys always have their owner. `selecting` is also a key,
  // so the frame takes focus back the moment marking ends. The scroll half rides with it,
  // `handleState`'s `scrollToItem` on every active-cell change: a run's advance can land the
  // head on a cell the list has not composed, where the bare ask would find no frame to aim
  // at - and unlike a keyed move, no `headMovesByKey` count re-asks it afterwards.
  LaunchedEffect(state.selectedCellId, state.mode, state.selecting) {
    if (state.commandFocusMayMove()) {
      state.scrollKeyMovedHead(onScreen, listState, requestHeadFocus)
    }
  }
  // `handleState`'s scroll half (`actions.tsx`'s `NotebookActions.handleState` →
  // `scrollToItem(…, 'auto', …)`): a *key* moved the head, so it is scrolled in if not
  // already fully on screen - 'auto' is a minimal align, which is the same `isFullyVisible`
  // guard the search scroll keeps. The refocus then asks *after* the scroll resolves: the
  // far jumps (`Shift End`, a heading leap) land on a cell the list had not composed when
  // the focus-following effect above ran, which left every later key landing nowhere.
  LaunchedEffect(state.headMovesByKey) {
    state.scrollKeyMovedHead(onScreen, listState) { requestHeadFocus() }
  }
  // The frame's three reports, named here at the composable's level: each is one branch, and
  // written inline they sat under the row's lambda and the `when` it holds.
  val focusOwned = { owned: Boolean -> frameOwnsFocus = owned }
  val enterCell = { id: String -> onCellFrameFocused(id) }
  val chromeTapped = { id: String ->
    when (id == state.selectedCellId) {
      true -> requestHeadFocus()
      false -> onCellFrameFocused(id)
    }
  }
  val keyContext = {
    NotebookKeyContext(
      state.mode,
      frameOwnsFocus,
      state.cells.firstOrNull { it.id == state.selectedCellId }?.kind,
    )
  }
  // The acts on every cell, in the one value the list hands each of them - see [EditorCellAsks].
  // Fourteen arrive as this composable's own parameters, and a bound reference compares
  // structurally, so the value is rebuilt each recomposition and still compares equal. The
  // long-press is the exception: it writes this list's own dialog state, so it is remembered once
  // rather than built on the spot, which is what ADR-0240 asks of an act a caller has to make
  // while composing.
  val openCondition = remember { { cellId: String, line: Int -> conditionPrompt = cellId to line } }
  val cellAsks = EditorCellAsks(
    onRunCell = onRunCell,
    onStop = onStopCell,
    onAnswerInput = onAnswerInput,
    onEditCell = onEditCell,
    onToggleBreakpoint = onToggleBreakpoint,
    onGutterLongPress = openCondition,
    completionsAt = completionsAt,
    hoverAt = hoverAt,
    signatureHelpAt = signatureHelpAt,
    onCellAction = onCellAction,
    onCellFocusChanged = onCellFocusChanged,
    onToggleSelected = onToggleSelected,
    onMarkdownEditRequested = onMarkdownEditRequested,
    onCaretLanded = onCaretLanded,
    onCaretTaken = onCaretTaken,
  )
  // **Beside the notebook, never instead of it** - see [EditorUiState.saveFailure]. A failure to
  // save is a state that goes on being true, so it is a banner over the document rather than
  // the snackbar an export's outcome gets, and there is nothing to remember having shown.
  //
  // The row and the list's own content are named here at the composable's level: written inline
  // they sat under the column, the list and the item, and every argument below read from four
  // levels down.
  val cellRow: @Composable (Int, Cell) -> Unit = { at, cell ->
    EditorCell(
      // What this cell draws by, as one reading - see [EditorCellReading]. The header's and the
      // output area's own holders are built here rather than in the cell, because they are what
      // the cell is and the list is what reads the document they come from.
      reading = EditorCellReading(
        header = CellHeaderState(
          cell = cell,
          executionCount = state.executionCounts[cell.id],
          execution = state.executionOf(cell.id),
          canPaste = state.clipboard.isNotEmpty(),
          // Null unless a run is being marked, which is what keeps the tick and the `⋮` from
          // ever being on screen together. The position is 1-based and is the screen reader's,
          // not the eye's - see [CellMark].
          mark = CellMark(cell.id in marked, position = at + 1).takeIf { state.selecting },
          // The asks can only answer while a session stands - `cellActionItems`'s own rule
          // about promising nothing that cannot come back.
          inspection = state.kernelConnected,
        ),
        outputs = CellOutputsState(
          outputs = state.outputs[cell.id].orEmpty(),
          hidden = cell.outputsHidden,
          scrolled = cell.outputsScrolled,
          search = state.outputSearchHighlightsOf(cell.id),
          inputRequest = state.inputRequests[cell.id],
        ),
        sourceRevision = state.sourceRevisions[cell.id] ?: 0,
        selected = state.selectedCellId == cell.id,
        markedCount = marked.size,
        // The reference's rule, read literally: the tint is on the cell node and the active
        // cell only joins it once the run holds more than one - `jp-mod-multiSelected` is
        // added at `count > 1` (`packages/notebook/src/widget.ts:2763-2765`).
        tinted = marked.size > 1 && cell.id in marked,
        mode = state.mode,
        // Rendered unless somebody opened this one - see [MarkdownEditing]. Read from the state
        // rather than remembered in the cell, because a run has to be able to close the editor.
        markdownRendered = state.isMarkdownRendered(cell.id),
        // Only the cell a tap asked for - a command that unrenders leaves the caret alone.
        markdownTakesCaret = state.markdownTakingCaret == cell.id,
        // Only ever non-zero on a collapsed heading, which is the reference's own condition for
        // drawing the row at all (`packages/cells/src/widget.ts:2424-2427`).
        hiddenBelow = state.hiddenSectionSize(cell.id),
        // One object for the whole notebook and all three cell types, which is what the command
        // is: `toggleAllLineNumbers` writes code, markdown and raw together.
        settings = settings,
        breakpoints = state.breakpointsByCellId[cell.id].orEmpty(),
        // The language server's own marks - see [EditorUiState.diagnosticsByCellId].
        diagnostics = state.diagnosticsByCellId[cell.id].orEmpty(),
        stoppedLine = state.stoppedLineOf(cell.id),
        headingPrefix = headingPrefixes[cell.id].orEmpty(),
        // Per cell rather than sliced once for the list, unlike the numbers above: a cell's
        // matches depend only on that cell - see [searchHighlightOf].
        search = state.searchHighlightOf(cell.id),
        cellInput = cellInput,
        // A pending jump names exactly one cell, so the state's landing is filtered to it
        // before it is handed down - every other cell's field sees null and does nothing.
        caretLanding = state.caretLanding?.takeIf { it.cellId == cell.id },
        // The chord's caret ask names exactly one cell, filtered the way `caretLanding` is.
        takesCaret = state.cellTakingCaret == cell.id,
      ),
      asks = cellAsks,
      modifier = state.cellFrameModifier(
        cellId = cell.id,
        headFocus = headFocus,
        onOwnsFocus = focusOwned,
        onEnterCell = enterCell,
        onChromeTap = chromeTapped,
      ),
    )
  }
  val rows: LazyListScope.() -> Unit = {
    // contentType as well as key: a code cell and a markdown cell compose to very different
    // trees, and telling the list so lets it reuse each kind against its own pool instead of
    // rebuilding whenever the two alternate.
    itemsIndexed(onScreen, key = { _, cell -> cell.id }, contentType = { _, cell -> cell.kind }) { at, cell ->
      cellRow(at, cell)
    }
    item(key = ADD_CELL_FOOTER_KEY, contentType = ADD_CELL_FOOTER_KEY) { AddCellFooter(onAdd = onAddCell) }
  }
  Column(modifier = modifier.fillMaxSize()) {
    state.saveFailure?.let { SaveFailureBanner(it) }
    LazyColumn(
      state = listState,
      // `testTagsAsResourceId` on the list, as the launcher and terminal surfaces set it:
      // the head frame's tag rides the accessibility dump a flow or a `uiautomator` capture
      // reads, which is how the focus owner is named from outside the app.
      modifier = Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.onPreviewKeyEvent { event ->
        dispatchNotebookKey(event, keyContext(), keyState, requestHeadFocus, onNotebookChord)
      },
      content = rows,
    )
  }
}

/**
 * How a cell's own frame is focusable and tappable.
 *
 * `tabIndex="0"` on the active cell alone (`packages/notebook/src/widget.ts:2734-2750`): only the
 * head's frame is a focus target, so the keyboard's focus walk reaches one surface. And
 * `_evtMouseDown` (`:3565-3600`): a press the children did not take lands on the cell, which is the
 * same activate the focus report makes - except the tap on the already-head's chrome asks the focus
 * directly, there being no selection change left to follow.
 *
 * The row's selector as the site answers it - the mode, `.jp-Cell:focus` as the reported ownership,
 * and the head cell's kind for `.jp-MarkdownCell:focus`, since the head frame is the only focusable
 * cell in command mode.
 */
@Composable
private fun EditorUiState.cellFrameModifier(
  cellId: String,
  headFocus: FocusRequester,
  onOwnsFocus: (Boolean) -> Unit,
  onEnterCell: (String) -> Unit,
  onChromeTap: (String) -> Unit,
): Modifier {
  val selected = cellId == selectedCellId
  return Modifier
    .then(
      when (selected) {
        true ->
          Modifier.headCellFrame(
            headFocus,
            onFocus = onOwnsFocus,
            // `_evtFocusIn`: focus entering the cell selects it into command mode.
            onEnter = { onEnterCell(cellId) },
          )
        false -> Modifier
      },
    )
    .cellChromeTap(enabled = !selecting, cellId = cellId) { onChromeTap(cellId) }
}

/**
 * `focusActiveCell`'s precondition as the one question the effect asks: command mode is where the
 * frame owns focus, marking is a touch surface that already cleared its own, and a caret ask is a
 * focus about to land - moving the frame under any of them steals the focus they are owed.
 */
private fun EditorUiState.commandFocusMayMove(): Boolean = commandKeyFocusMayMove() && !selecting

/**
 * [commandFocusMayMove] minus its `!selecting`: a marking started by the keys themselves still
 * wants the frame back, or the next `Shift`+arrow has no focus owner to land on. The selecting
 * clause stands down for the key-driven effect alone - a touch-started marking cleared focus on
 * purpose and a key can only have reached the list while something in it was focused.
 */
private fun EditorUiState.commandKeyFocusMayMove(): Boolean = mode == CellMode.COMMAND &&
  cellTakingCaret == null &&
  markdownTakingCaret == null &&
  caretLanding == null

/**
 * The scroll-and-refocus one key-driven head move asks for - `handleState`'s `scrollToItem(…,
 * 'auto', …)` half, 'auto' being the minimal align the `isFullyVisible` guard states. The
 * refocus asks *after* the scroll resolves, because it is the far jumps' reason for existing:
 * `Shift`+`End` lands on a cell the list had not composed when the focus-following effect ran.
 */
private suspend fun EditorUiState.scrollKeyMovedHead(
  onScreen: List<Cell>,
  listState: LazyListState,
  requestHeadFocus: () -> Unit,
) {
  val at = onScreen.indexOfFirst { it.id == selectedCellId }
  if (at >= 0 && !listState.isFullyVisible(at)) listState.animateScrollToItem(at)
  if (commandKeyFocusMayMove()) requestHeadFocus()
}

/**
 * The two things a chord's life is carried in. [claimedKeys] holds the key codes a down-stroke
 * took: a claimed press is ours end to end, so its up is consumed with it - an Escape up left
 * to propagate reaches the platform's Esc→Back translation, which fires `onBackPressed` the
 * moment command mode has already landed and no `BackHandler` stands enabled.
 *
 * [pending] is Lumino's open sequence - the first half of a `["D","D"]`-shaped row, kept with
 * its mode because a mode change is upstream's reset of the keystroke array and ours too.
 */
private class NotebookKeyState {
  val claimedKeys = mutableSetOf<Int>()
  var pending: Pair<CellMode, NotebookChord>? = null
}

/**
 * One hardware event against the keymap - see [NotebookKeyState] for what is remembered
 * between events.
 */
private fun dispatchNotebookKey(
  event: KeyEvent,
  context: NotebookKeyContext,
  keyState: NotebookKeyState,
  requestHeadFocus: () -> Unit,
  onNotebookChord: (NotebookChordIntent) -> Unit,
): Boolean {
  if (event.type == KeyEventType.KeyUp) return keyState.claimedKeys.remove(event.nativeKeyEvent.keyCode)
  return event.type == KeyEventType.KeyDown &&
    claimNotebookKey(event, context, keyState, requestHeadFocus, onNotebookChord)
}

/**
 * A key-down the list previews: resolve the chord through [notebookChord]'s three answers, then
 * claim and act on it. A [NotebookChordResolution.Pending] stroke is claimed without dispatch -
 * `D` is ours while the second half of `["D","D"]` is open - and a miss drops the sequence, so
 * the stroke resolves fresh.
 */
private fun claimNotebookKey(
  event: KeyEvent,
  context: NotebookKeyContext,
  keyState: NotebookKeyState,
  requestHeadFocus: () -> Unit,
  onNotebookChord: (NotebookChordIntent) -> Unit,
): Boolean {
  val pending = keyState.pending?.takeIf { it.first == context.mode }?.second
  return when (val resolved = notebookChord(context, event.chord(), pending)) {
    NotebookChordResolution.Pending -> {
      keyState.pending = context.mode to event.chord()
      keyState.claimedKeys += event.nativeKeyEvent.keyCode
      true
    }
    NotebookChordResolution.Unbound -> {
      keyState.pending = null
      false
    }
    is NotebookChordResolution.Bound -> {
      keyState.pending = null
      keyState.claimedKeys += event.nativeKeyEvent.keyCode
      dispatchBound(intent = resolved.intent, requestHeadFocus, onNotebookChord)
      true
    }
  }
}

/**
 * A completed binding, delivered where it is owned: `enter-command-mode` "just unfocuses the
 * editor" upstream (`actions.tsx`'s `enterCommandMode`) and where focus goes is ours to answer -
 * the head cell's frame, which is command mode's owner. Every other intent is the ViewModel's.
 */
private fun dispatchBound(
  intent: NotebookChordIntent,
  requestHeadFocus: () -> Unit,
  onNotebookChord: (NotebookChordIntent) -> Unit,
) {
  when (intent == NotebookChordIntent.EnterCommandMode) {
    true -> requestHeadFocus()
    false -> onNotebookChord(intent)
  }
}
