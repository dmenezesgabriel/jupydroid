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
import com.jupydroid.app.domain.model.Breakpoint
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.IndentUnit
import com.jupydroid.app.domain.model.KernelInputRequest
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.domain.port.LanguageSignatureHelp
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.editorPalette

/**
 * One cell of the notebook: its header, its editor and its outputs.
 *
 * Its own file rather than a corner of [EditorScreen], which is what the file-length gate asked
 * for when the table of contents pane pushed that one past 500 lines - and the seam it asked for
 * was already there. The screen wires a document to its bars and decides where the table of
 * contents goes; this draws one cell and knows nothing about either.
 */
@Composable
internal fun EditorCell(
  cell: Cell,
  outputs: List<CellOutput>,
  /** The `input()` this cell's run is waiting on, or null - see [InputPromptField]. */
  inputRequest: KernelInputRequest?,
  executionCount: Int?,
  sourceRevision: Int,
  execution: CellExecution?,
  canPaste: Boolean,
  selected: Boolean,
  mark: CellMark?,
  markedCount: Int,
  tinted: Boolean,
  mode: CellMode,
  onRun: () -> Unit,
  onStop: () -> Unit,
  onAnswerInput: (String) -> Unit,
  onSourceEdited: (String) -> Unit,
  /** `(cellId, code, cursorOffset)` - the language server keeps one document per cell. */
  completionsAt: suspend (cellId: String, code: String, cursorOffset: Int) -> CompletionResult,
  /**
   * `(cellId, code, cursorOffset)` - the "Symbol info" ask. Answers null where no
   * server or definition can respond, which the field then simply does not show.
   */
  hoverAt: suspend (cellId: String, code: String, cursorOffset: Int) -> LanguageHover? = NO_HOVER,
  /**
   * `(cellId, code, cursorOffset)` - the signature-help ask. Driven by typing like
   * [completionsAt]: a `(` or `,` inside a call asks, and the card stays while the call does.
   */
  signatureHelpAt: suspend (
    cellId: String,
    code: String,
    cursorOffset: Int,
  ) -> LanguageSignatureHelp? = NO_SIGNATURE_HELP,
  /**
   * Whether a session can answer the inspect rows, so the menu and this cell's accessibility
   * context menu only promise what can come back - `EditorUiState.kernelConnected`.
   */
  inspectionOffered: Boolean = false,
  onCellAction: (CellAction, CellEditorText) -> Unit,
  onFocusChanged: (Boolean) -> Unit,
  onToggleSelected: () -> Unit,
  markdownRendered: Boolean,
  markdownTakesCaret: Boolean,
  onMarkdownEditRequested: () -> Unit,
  /** How many cells this heading is hiding, or 0 when it is hiding none - see [HiddenCellsRow]. */
  hiddenBelow: Int,
  /** `notebook:toggle-all-cell-line-numbers`, the notebook's - see [gutterWidth]. */
  lineNumbersShown: Boolean,
  /** See [codeSourceStyle]. */
  codeFontSizeSp: Int,
  /** Code cells only, see [CodeCellField]'s own parameter. */
  wrapEnabled: Boolean,
  /** Code cells only, see [CodeCellField]'s own parameter. */
  completionEnabled: Boolean,
  /** Breakpoints set on this cell, by line - code cells only. See [NotebookDebugger]. */
  breakpoints: List<Breakpoint>,
  /** The language server's diagnostics on this cell, by line - code cells only. See [NotebookDiagnostics]. */
  diagnostics: List<CellDiagnostic>,
  /** A tap in this cell's gutter, reporting the one-based line it hit. */
  onGutterTap: (line: Int) -> Unit,
  /** A long-press on an armed line's gutter, reporting the one-based line it hit. */
  onGutterLongPress: (line: Int) -> Unit,
  /** Where the kernel is paused in this cell, one-based, or null - code cells only. See [NotebookDebugger]. */
  stoppedLine: Int?,
  /** `toc:display-numbering`'s answer for this cell's heading, or `""` - see [MarkdownCell]. */
  headingPrefix: String,
  /** What the find bar found in this cell's **source** - see [CellSearchHighlight]. */
  search: CellSearchHighlight,
  /**
   * What it found in this cell's outputs, one entry per *rendered* output and in their order -
   * empty while the `output` filter is off, which is its default.
   */
  outputSearch: List<CellSearchHighlight>,
  /** `notebook:toggle-autoclosing-brackets`, universal - code cells only, like the reference's. */
  autoClosingBrackets: Boolean,
  /** `indentUnit` - the level a `:` line adds; see `EditorSettings.indentUnit`. */
  indentUnit: IndentUnit,
  cellInput: FocusedCellInput,
  /**
   * A definition jump waiting to be taken, or null - `EditorUiState.caretLanding` already
   * filtered to this cell, so it is non-null only where the jump lands. [CodeCellField] applies
   * the caret and the flash, then [onCaretLanded] clears the state's one-shot.
   */
  caretLanding: DefinitionTarget? = null,
  /** Told once the landing was applied - `NotebookCellEdits.caretLanded` under another name. */
  onCaretLanded: () -> Unit = {},
  /**
   * `true` when a command asked this cell's field to take the caret - `EditorUiState.cellTakingCaret`
   * already filtered to this cell, so only the cell a run chord or an enter-edit-mode made ever
   * sees it. Code and raw cells; a markdown cell's ask comes down [markdownTakesCaret] instead.
   */
  takesCaret: Boolean = false,
  /** Told once the field took the caret - `NotebookCellEdits.caretTaken` wired through. */
  onCaretTaken: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  // One text state per cell, owned here rather than inside the field: a cell has one source, and
  // the caret in it is read by the cell's actions as well as by the field. Created whether or not
  // a field is on screen, so collapsing a cell and expanding it keeps the caret and the typing
  // history instead of re-seeding from the model.
  val field = rememberTextFieldState(cell.source)
  // **Here and not in the field**, which is the seam [CellSourceTracking] records: a change of type
  // composes a different field over this same state, and a counter seeded per field would start
  // already up to date and adopt the rewrite that came with the change.
  adoptRewrittenSource(field, cell.source, sourceRevision)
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
  val act = cellAct(
    readText = { CellEditorText(field.text.toString(), field.selection) },
    onSymbolAsk = { symbolAsk++ },
    onRenameAsk = { renameAsk = it },
    onChooseLevel = { pickingLevel = true },
    onCellAction = onCellAction,
  )
  // The one rule both the stripe and the editor's border hang off - see [cellIsBeingEdited].
  val editing = cellIsBeingEdited(selected, mode)
  val stripe = cellStripe(
    selected = selected,
    mode = mode,
    status = execution?.status ?: ExecutionStatus.NOT_STARTED,
    palette = editorPalette,
  )
  // The source area's pieces, each named at the cell's own level. Written inline they sat under
  // this frame's content block, the input `Box`, the kind's `when` and the arm's own content
  // block - four levels to read one arm. Named here, each arm is one call and each field's
  // arguments are read from the left margin.
  val fold = cell.headingLevel?.let { HeadingFold(it, cell.headingCollapsed) }
  val toggleHeadingCollapse = { act(CellAction.ToggleHeadingCollapse) }
  val completionsFor: suspend (String, Int) -> CompletionResult = { code, cursorOffset ->
    completionsAt(cell.id, code, cursorOffset)
  }
  val hoverFor: suspend (String, Int) -> LanguageHover? = { code, cursorOffset -> hoverAt(cell.id, code, cursorOffset) }
  val signatureHelpFor: suspend (String, Int) -> LanguageSignatureHelp? = { code, cursorOffset ->
    signatureHelpAt(cell.id, code, cursorOffset)
  }
  val codeArea: @Composable () -> Unit = {
    CodeCellField(
      state = field,
      onSourceEdited = onSourceEdited,
      completionsAt = completionsFor,
      hoverAt = hoverFor,
      signatureHelpAt = signatureHelpFor,
      symbolAsk = symbolAsk,
      input = cellInput,
      lineNumbersShown = lineNumbersShown,
      codeFontSizeSp = codeFontSizeSp,
      wrapEnabled = wrapEnabled,
      completionEnabled = completionEnabled,
      breakpoints = breakpoints,
      diagnostics = diagnostics,
      onGutterTap = onGutterTap,
      onGutterLongPress = onGutterLongPress,
      stoppedLine = stoppedLine,
      search = search,
      autoClosingBrackets = autoClosingBrackets,
      indentUnit = indentUnit,
      caretLanding = caretLanding,
      onCaretLanded = onCaretLanded,
      takesCaret = takesCaret,
      onCaretTaken = onCaretTaken,
      fieldName = CODE_CELL_NAME,
      modifier = Modifier.fillMaxWidth().cellEditorBox(editing),
    )
  }
  val markdownArea: @Composable () -> Unit = {
    CellAttachmentImagesResolved(cell.preserved) {
      MarkdownCell(
        state = field,
        source = cell.source,
        rendered = markdownRendered,
        // Null on anything that is not a heading, which is the reference's `level > 0` guard.
        fold = fold,
        onToggleHeadingCollapse = toggleHeadingCollapse,
        headingPrefix = headingPrefix,
        editing = editing,
        onEditRequested = onMarkdownEditRequested,
        onSourceEdited = onSourceEdited,
        input = cellInput,
        takesCaret = markdownTakesCaret,
        lineNumbersShown = lineNumbersShown,
        codeFontSizeSp = codeFontSizeSp,
        search = search,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
  // The code cell's panel rather than the markdown editor's: the reference gives a raw
  // cell no styling of its own, so it draws in the same input area a code cell does.
  val rawArea: @Composable () -> Unit = {
    RawCellField(
      state = field,
      onSourceEdited = onSourceEdited,
      input = cellInput,
      lineNumbersShown = lineNumbersShown,
      codeFontSizeSp = codeFontSizeSp,
      search = search,
      takesCaret = takesCaret,
      onCaretTaken = onCaretTaken,
      modifier = Modifier.fillMaxWidth().cellEditorBox(editing),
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
      onFocusChanged = onFocusChanged,
      shown = shownSource,
    )
  }
  // The whole cell carries its actions for a screen reader, not only the `⋮` that opens them.
  CellFrame(
    stripe = stripe,
    tint = when (tinted) {
      true -> editorPalette.cellMultiSelected
      false -> Color.Unspecified
    },
    modifier = modifier.cellCustomActions(
      state = CellActionState(
        cell = cell,
        canPaste = canPaste,
        // What *this* cell's menu will act on: the whole run when it is in it, itself when not.
        selecting = mark != null,
        count = markedCount.takeIf { mark?.checked == true } ?: 1,
        inspection = inspectionOffered,
      ),
      onAction = act,
    ),
  ) {
    CellHeader(
      state = CellHeaderState(
        cell = cell,
        executionCount = executionCount,
        execution = execution,
        canPaste = canPaste,
        mark = mark,
        inspection = inspectionOffered,
      ),
      onToggleSelected = onToggleSelected,
      // One Run for both kinds now: `runCells` is what decides that a code cell reaches the kernel
      // and a markdown cell renders, exactly as `Private.runCells` does.
      onRun = onRun,
      onStop = onStop,
      onCellAction = act,
    )
    Spacer(modifier = Modifier.height(Spacing.xs))
    sourceArea()
    CellOutputs(
      state = CellOutputsState(
        outputs = outputs,
        hidden = cell.outputsHidden,
        scrolled = cell.outputsScrolled,
        search = outputSearch,
        inputRequest = inputRequest,
      ),
      onExpand = { act(CellAction.ToggleOutputsHidden) },
      onAnswerInput = onAnswerInput,
    )
    // Inside this cell's frame rather than between it and the next, because that is what it is
    // about: the reference appends the button to the heading cell's own node (`widget.ts:2429`).
    if (hiddenBelow > 0) {
      HiddenCellsRow(count = hiddenBelow, onExpand = toggleHeadingCollapse)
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

/** A cell whose caller never wired the ask has nothing to show - [NO_COMPLETIONS]'s own rule. */
private val NO_HOVER: suspend (String, String, Int) -> LanguageHover? = { _, _, _ -> null }

/** The same for signature help - [CodeCellField]'s own `NO_SIGNATURE_HELP` one level up. */
private val NO_SIGNATURE_HELP: suspend (String, String, Int) -> LanguageSignatureHelp? = { _, _, _ -> null }
