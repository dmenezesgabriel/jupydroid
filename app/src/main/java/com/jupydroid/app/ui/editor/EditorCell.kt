package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.editorPalette

/**
 * One cell of the notebook: its header, its editor and its outputs.
 *
 * Its own file rather than a corner of [EditorScreen], which is what the file-length gate asked
 * for when the table of contents pane pushed that one past 500 lines - and the seam it asked for
 * was already there. The screen wires a document to its bars and decides where the table of
 * contents goes; this draws one cell and knows nothing about either.
 *
 * **Forty-two parameters became three**: the twenty-six values travel as the [EditorCellReading] the
 * list builds once per cell - carrying the [CellHeaderState] and [CellOutputsState] this composable
 * used to build - and the fifteen acts as [EditorCellAsks], the pair the fields already take
 * (ADR-0245, ADR-0246). The acts take the cell id as an argument, so one value serves the whole
 * list and this composable binds its own id where it already binds its language asks.
 *
 * ```
 * EditorCell(reading = EditorCellReading(header = CellHeaderState(cell = cell), cellInput = input), asks = asks)
 * ```
 */
@Composable
internal fun EditorCell(
  reading: EditorCellReading,
  /** The acts on this cell - see [EditorCellAsks]. */
  asks: EditorCellAsks,
  modifier: Modifier = Modifier,
) {
  // The members the body chains from, named at this level rather than read through the reading:
  // `header.cell.source` and its neighbours are more than one link each, which the one-link rule
  // refuses, and every expression below then reads from the left margin as it did before the
  // holders arrived.
  val header = reading.header
  val cell = header.cell
  val execution = header.execution
  val mark = header.mark
  val markedCount = reading.markedCount
  // One text state per cell, owned here rather than inside the field: a cell has one source, and
  // the caret in it is read by the cell's actions as well as by the field. Created whether or not
  // a field is on screen, so collapsing a cell and expanding it keeps the caret and the typing
  // history instead of re-seeding from the model.
  val field = rememberTextFieldState(cell.source)
  // **Here and not in the field**, which is the seam [CellSourceTracking] records: a change of type
  // composes a different field over this same state, and a counter seeded per field would start
  // already up to date and adopt the rewrite that came with the change.
  adoptRewrittenSource(field, cell.source, reading.sourceRevision)
  // Every action carries what this cell's field is holding, read when the action is chosen rather
  // than when the menu was built. Only Split reads it, and it is the one action that is not a pure
  // function of the document - see [CellEditorText]. Both surfaces dispatch through here, so the
  // accessibility context menu gets it too.
  //
  // **All but two**: `SymbolInfo` is answered here and not dispatched, because what it needs is
  // the caret this cell owns and the popup the field draws - [ChooseHeadingLevel]'s own shape of
  // a row the surface itself answers, so `CellEdits` never sees an ask that is not an edit. The
  // token and not a boolean: a second tap must re-ask even with nothing else changed, and a
  // remembered boolean that was already true would not.
  //
  // `RenameSymbol` is the other one - the dialog it opens is prefilled from the identifier under
  // this field's caret, which only the surface can read. Its confirmation dispatches
  // [CellAction.RenameTo] through the same door every other action takes - and a tap with no
  // identifier under the caret forwards through that door too, as the ask machine's "No result."
  // miss. The text and caret are frozen at the tap: a field edit while the dialog is open cannot
  // move the ask underneath it.
  var symbolAsk by remember { mutableIntStateOf(0) }
  var renameAsk by remember { mutableStateOf<CellEditorText?>(null) }
  var pickingLevel by remember { mutableStateOf(false) }
  // The cell id bound into the ask the whole cell shares, so the two doors below hand the list the
  // cell its act is about.
  val onCellAction = { action: CellAction, editor: CellEditorText -> asks.onCellAction(cell.id, action, editor) }
  val act = cellAct(
    readText = { CellEditorText(field.text.toString(), field.selection) },
    onSymbolAsk = { symbolAsk++ },
    onRenameAsk = { renameAsk = it },
    onChooseLevel = { pickingLevel = true },
    onCellAction = onCellAction,
  )
  // The three kinds' one edit door, bound once: a markdown, raw and code field all report through
  // it. Remembered for `codeAsks`'s reason - ADR-0246's rule that a caller which has to bind an
  // act on the spot owns it, or the fields' holders carry a fresh lambda at every recomposition.
  val onSourceEdited = remember(asks, cell.id) { { source: String -> asks.onEditCell(cell.id, source) } }
  // The one rule both the stripe and the editor's border hang off - see [cellIsBeingEdited].
  val editing = cellIsBeingEdited(reading.selected, reading.mode)
  val stripe = cellStripe(
    selected = reading.selected,
    mode = reading.mode,
    status = execution?.status ?: ExecutionStatus.NOT_STARTED,
    palette = editorPalette,
  )
  // The source area's pieces, each named at the cell's own level. Written inline they sat under
  // this frame's content block, the input `Box`, the kind's `when` and the arm's own content
  // block - four levels to read one arm. Named here, each arm is one call and each field's
  // arguments are read from the left margin.
  val fold = cell.headingLevel?.let { HeadingFold(it, cell.headingCollapsed) }
  val toggleHeadingCollapse = { act(CellAction.ToggleHeadingCollapse) }
  // The acts a code field takes, in the one value it takes them as. Built inside `remember`
  // because the three language asks are bound to this cell here, and a holder rebuilt on every
  // recomposition would carry fresh lambdas, compare unequal against the last one, and stop the
  // field being skipped - ADR-0246's rule that a caller passes acts it owns, met by owning them
  // here instead.
  val codeAsks = remember(asks, cell.id) {
    CellFieldAsks(
      onSourceEdited = onSourceEdited,
      onCaretTaken = asks.onCaretTaken,
      onGutterTap = { line -> asks.onToggleBreakpoint(cell.id, line) },
      onGutterLongPress = { line -> asks.onGutterLongPress(cell.id, line) },
      onCaretLanded = asks.onCaretLanded,
      completionsAt = { code, cursorOffset -> asks.completionsAt(cell.id, code, cursorOffset) },
      hoverAt = { code, cursorOffset -> asks.hoverAt(cell.id, code, cursorOffset) },
      signatureHelpAt = { code, cursorOffset -> asks.signatureHelpAt(cell.id, code, cursorOffset) },
    )
  }
  val codeArea: @Composable () -> Unit = {
    CodeCellField(
      state = field,
      asks = codeAsks,
      reading = CodeFieldReading(
        settings = reading.settings,
        search = reading.search,
        takesCaret = reading.takesCaret,
        fieldName = CODE_CELL_NAME,
        symbolAsk = symbolAsk,
        input = reading.cellInput,
        breakpoints = reading.breakpoints,
        diagnostics = reading.diagnostics,
        stoppedLine = reading.stoppedLine,
        caretLanding = reading.caretLanding,
      ),
      modifier = Modifier.fillMaxWidth().cellEditorBox(editing),
    )
  }
  // The markdown cell's one face, drawn in whatever frame the fold row hands it - named at this
  // level for the reason every other slot here is.
  val markdownFace: @Composable (Modifier) -> Unit = { frame ->
    MarkdownCell(
      state = field,
      reading = MarkdownCellReading(
        source = cell.source,
        rendered = reading.markdownRendered,
        headingPrefix = reading.headingPrefix,
        frame = frame,
        field = CellFieldReading(
          settings = reading.settings,
          search = reading.search,
          editing = editing,
          takesCaret = reading.markdownTakesCaret,
        ),
      ),
      onEditRequested = { asks.onMarkdownEditRequested(cell.id) },
      onSourceEdited = onSourceEdited,
    )
  }
  val markdownArea: @Composable () -> Unit = {
    CellAttachmentImagesResolved(cell.preserved) {
      HeadingFoldRow(
        fold = fold,
        rendered = reading.markdownRendered,
        onToggle = toggleHeadingCollapse,
        content = markdownFace,
      )
    }
  }
  // The code cell's panel rather than the markdown editor's: the reference gives a raw
  // cell no styling of its own, so it draws in the same input area a code cell does.
  val rawArea: @Composable () -> Unit = {
    RawCellField(
      state = field,
      asks = CellFieldAsks(onSourceEdited = onSourceEdited, onCaretTaken = asks.onCaretTaken),
      input = reading.cellInput,
      reading = CellFieldReading(
        settings = reading.settings,
        search = reading.search,
        editing = editing,
        takesCaret = reading.takesCaret,
      ),
      modifier = Modifier.fillMaxWidth(),
    )
  }
  val expandCollapsed = { act(CellAction.ToggleSourceHidden) }
  val cellRenamed = { asked: CellEditorText, name: String ->
    renameAsk = null
    onCellAction(CellAction.RenameTo(name), asked)
  }
  val dismissRename = { renameAsk = null }
  val shownSource: @Composable () -> Unit = {
    when (cell.kind) {
      CellKind.CODE -> codeArea()
      CellKind.MARKDOWN -> markdownArea()
      CellKind.RAW -> rawArea()
    }
  }
  val sourceArea: @Composable () -> Unit = {
    CellSourceArea(
      hidden = cell.sourceHidden,
      collapsedPreview = firstNonEmptyLine(cell.source),
      onExpandCollapsed = expandCollapsed,
      onFocusChanged = { focused -> asks.onCellFocusChanged(cell.id, focused) },
      shown = shownSource,
    )
  }
  // The whole cell carries its actions for a screen reader, not only the `⋮` that opens them.
  CellFrame(
    stripe = stripe,
    tint = when (reading.tinted) {
      true -> editorPalette.cellMultiSelected
      false -> Color.Unspecified
    },
    modifier = modifier.cellCustomActions(
      state = CellActionState(
        cell = cell,
        canPaste = header.canPaste,
        // What *this* cell's menu will act on: the whole run when it is in it, itself when not.
        selecting = mark != null,
        count = markedCount.takeIf { mark?.checked == true } ?: 1,
        inspection = header.inspection,
      ),
      onAction = act,
    ),
  ) {
    CellHeader(
      state = header,
      onToggleSelected = { asks.onToggleSelected(cell.id) },
      // One Run for both kinds now: `runCells` is what decides that a code cell reaches the kernel
      // and a markdown cell renders, exactly as `Private.runCells` does.
      onRun = { asks.onRunCell(cell) },
      onStop = asks.onStop,
      onCellAction = act,
    )
    Spacer(modifier = Modifier.height(Spacing.xs))
    sourceArea()
    CellOutputs(
      state = reading.outputs,
      onExpand = { act(CellAction.ToggleOutputsHidden) },
      onAnswerInput = { answer -> asks.onAnswerInput(cell.id, answer) },
    )
    // Inside this cell's frame rather than between it and the next, because that is what it is
    // about: the reference appends the button to the heading cell's own node (`widget.ts:2429`).
    if (reading.hiddenBelow > 0) {
      HiddenCellsRow(count = reading.hiddenBelow, onExpand = toggleHeadingCollapse)
    }
    // The second step the accessibility context menu's `Change to heading…` row asked for - the
    // menu opens the same surface from its own `pickingLevel`, which never leaves that composable.
    HeadingLevelSurface(
      expanded = pickingLevel,
      onDismiss = { pickingLevel = false },
      onAction = { heading ->
        pickingLevel = false
        act(heading)
      },
    )
    // The dialog the "Rename symbol…" row opened: prefilled with the identifier under the
    // frozen caret, confirming dispatches the ask with the same frozen text.
    RenameSymbolAsk(asked = renameAsk, onConfirm = cellRenamed, onDismiss = dismissRename)
  }
}

/**
 * The dispatch [EditorCell]'s three surface-answered actions go through - `SymbolInfo`,
 * `RenameSymbol` and `ChooseHeadingLevel` are held in the cell's own state (see the asks above
 * the call site) rather than forwarded, while everything else goes to `onCellAction` with the
 * field's text. A builder rather than an inline `when`: the four branches took the composable
 * past detekt's complexity cap, and the seam is a real one - which asks a surface answers
 * itself is the dispatch's question, not the cell's drawing.
 */
private fun cellAct(
  readText: () -> CellEditorText,
  onSymbolAsk: () -> Unit,
  onRenameAsk: (CellEditorText?) -> Unit,
  onChooseLevel: () -> Unit,
  onCellAction: (CellAction, CellEditorText) -> Unit,
): (CellAction) -> Unit = { action ->
  when (action) {
    CellAction.SymbolInfo -> onSymbolAsk()
    CellAction.RenameSymbol -> renameAct(action, readText, onRenameAsk, onCellAction)
    // The menu answers this row itself (`pickingLevel` in [CellActions]); the accessibility
    // context menu's copy of the row only reaches here, and it asks for the same second step.
    CellAction.ChooseHeadingLevel -> onChooseLevel()
    is CellAction.Insert, is CellAction.InsertAbove, is CellAction.ChangeKind, is CellAction.ChangeToHeading,
    is CellAction.InsertHeading, is CellAction.Merge, CellAction.Split, CellAction.StartSelecting,
    CellAction.GoToDefinition, CellAction.FormatCell, is CellAction.RenameTo, CellAction.Copy, CellAction.Cut,
    CellAction.Paste, is CellAction.Move, CellAction.Duplicate, CellAction.Delete, CellAction.ClearOutputs,
    CellAction.ToggleSourceHidden, CellAction.ToggleOutputsHidden, CellAction.ToggleHeadingCollapse,
    CellAction.ToggleOutputsScrolled,
    -> onCellAction(action, readText())
  }
}

/** The `RenameSymbol` arm: the identifier under the field's frozen caret, or the ask's own miss. */
private fun renameAct(
  action: CellAction,
  readText: () -> CellEditorText,
  onRenameAsk: (CellEditorText?) -> Unit,
  onCellAction: (CellAction, CellEditorText) -> Unit,
) {
  renameSymbolTapped(
    readText(),
    onIdentifier = onRenameAsk,
    onMiss = { onCellAction(action, it) },
  )
}

/**
 * The dialog the "Rename symbol…" row opens, present only while an ask is waiting.
 *
 * Prefilled with the identifier under the *frozen* caret - the text and caret were captured at the
 * tap, so a field edit while the dialog is open cannot move the ask underneath it - and confirming
 * dispatches the rename with that same frozen text.
 */
@Composable
private fun RenameSymbolAsk(
  asked: CellEditorText?,
  onConfirm: (CellEditorText, String) -> Unit,
  onDismiss: () -> Unit,
) {
  if (asked == null) return
  RenameSymbolDialog(
    currentName = identifierUnderCaret(asked),
    onConfirm = { name -> onConfirm(asked, name) },
    onDismiss = onDismiss,
  )
}

/**
 * A cell's source area: the collapsed preview where the source is hidden, and otherwise the field
 * its kind draws - both inside the focus listener.
 *
 * Wrapped so the listener sits on the *input area* rather than the whole cell, which is the
 * distinction JupyterLab draws in `_evtFocusIn`: focus anywhere in a cell selects it, but only focus
 * inside the editor means edit mode. Put on the cell, the header's buttons would count as typing.
 *
 * Collapsed beats every other source state: there is nothing to type into, and the tap that expands
 * must not also land in a text field.
 */
@Composable
private fun CellSourceArea(
  hidden: Boolean,
  collapsedPreview: String,
  onExpandCollapsed: () -> Unit,
  onFocusChanged: (Boolean) -> Unit,
  shown: @Composable () -> Unit,
) {
  Box(modifier = onCellInputFocus(onFocusChanged)) {
    if (hidden) {
      CollapsedCell(preview = collapsedPreview, description = COLLAPSED_SOURCE, onExpand = onExpandCollapsed)
      return@Box
    }
    shown()
  }
}

/** The identifier the ask froze its caret on, or empty where it sat on none. */
private fun identifierUnderCaret(asked: CellEditorText): String {
  val source = asked.source
  val caret = asked.caret
  val span = identifierSpanAt(source, caret.end) ?: return ""
  return source.substring(span.min, span.max)
}

/** What a screen reader calls a notebook code cell's text field. */
private const val CODE_CELL_NAME = "Code cell"
