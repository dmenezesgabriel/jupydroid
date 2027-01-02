package com.jupydroid.app.ui.terminal

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jupydroid.app.ui.editor.codeTextStyle
import kotlin.math.roundToInt

/**
 * The pane's own layers over one another: [TerminalCanvas] drawing every glyph, [TerminalInputField]
 * taking the whole area's input, the selection toolbar and its handles, and the link the last tap
 * asked about. [TerminalPaneScreen] owns the frame - the Scaffold, the bar and the key row - and
 * this owns the pane it frames.
 *
 * **The gesture `Box` is the ancestor of both the canvas and the field**, rather than
 * `Modifier.scrollable` on either sibling: on device, a `Modifier.scrollable` on `TerminalCanvas`
 * never once saw a real drag, because `TerminalInputField`'s own `BasicTextField` already consumes
 * touch movement in `PointerEventPass.Main`. `PointerEventPass.Initial` runs
 * ancestor-to-descendant, ahead of the field's pass, so consuming a drag here is what actually
 * pre-empts it.
 *
 * ```
 * TerminalPaneBody(padding, viewModel, state, inputState, applicationCursorKeys)
 * ```
 *
 * @param applicationCursorKeys the shell's DECCKM mode, read on every key rather than once at
 *   composition - a shell can flip it at any time (entering `vi` does).
 */
@Composable
internal fun TerminalPaneBody(
  padding: PaddingValues,
  viewModel: TerminalPaneViewModel,
  state: TerminalPaneUiState,
  inputState: TextFieldState,
  applicationCursorKeys: () -> Boolean,
) {
  val selector = viewModel.selector
  val selectionState = selector.selection
  val selection by selectionState.collectAsStateWithLifecycle()
  val fontSizeSp = state.fontSizeSp
  // The one style [TerminalCanvas]'s glyphs and [terminalCellMetrics]'s own measurement share -
  // resolved here rather than inside `TerminalCanvas`, which no longer reads the setting itself.
  val textStyle = codeTextStyle(fontSize = fontSizeSp.sp)
  // the last cell size [TerminalCanvas] reported, so a drag's own
  // pixel delta can be turned into rows, and a press into a cell, without waiting for a fresh
  // `onGridSizeChanged` call - `terminalCellMetrics`'s own measurement never changes mid-gesture,
  // only mid-recomposition.
  var cellPx by remember { mutableStateOf(Size(1f, 1f)) }
  // How wide the font draws each code point, remembered here rather than inside `TerminalCanvas`:
  // the canvas is re-keyed on `state.redraw` below, and a table rebuilt with it would re-measure
  // the whole screen for every output chunk a TUI writes (ADR-0219).
  val glyphAdvances = rememberTerminalGlyphAdvances(textStyle)
  // Where the gesture `Box` sits in the root, which is where the floating toolbar is placed.
  var gestureBox by remember { mutableStateOf<LayoutCoordinates?>(null) }
  // The printed address a tap asked to open, until the dialog naming it is answered.
  var tappedLink by remember { mutableStateOf<String?>(null) }
  // A handle under a finger, while which the floating toolbar is hidden, as `TextView`'s is.
  var handleHeld by remember { mutableStateOf(false) }
  val haptics = LocalHapticFeedback.current
  val uriHandler = LocalUriHandler.current
  val copyToClipboard = rememberTerminalClipboardCopy()
  val pasteFromClipboard = rememberTerminalClipboardPaste(viewModel.emulator::paste)
  // The canvas sits `terminalMargin` in from the `Box` the gestures are read on.
  val canvasInsetPx = with(LocalDensity.current) { terminalMargin.toPx() }
  val emulator = viewModel.emulator
  val screen = emulator.screen
  val grid = screen.grid
  val cellAt: (Offset) -> TerminalCellPosition = { point ->
    val outsideTheMargin = point - Offset(canvasInsetPx, 0f)
    terminalCellAt(outsideTheMargin, cellPx, IntSize(screen.columns, screen.rows), state.topRow)
  }
  val onScrollBy: (Float) -> Unit = { delta ->
    val cellHeight = cellPx.height
    viewModel.scrollBy(delta, cellHeight.toInt())
  }
  val onPositioned: (LayoutCoordinates) -> Unit = { gestureBox = it }
  val onLongPress: (Offset) -> Unit = { point ->
    // `TerminalView.onLongPress` (termux-app `3df69d1d`) confirms the press the same way.
    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
    val cell = cellAt(point)
    selector.selectWordAt(cell.column, cell.row)
  }
  val onTap: (Offset) -> Boolean = { point ->
    // `TermuxTerminalViewClient.onSingleTapUp` (termux-app `3df69d1d`): a tap while selecting
    // only ends the selection, and otherwise may follow a link.
    val selecting = selectionState.value != null
    selector.clear()
    val cell = cellAt(point)
    val link = grid.linkToOpenAt(cell.column, cell.row)
    tappedLink = link.takeIf { !selecting }
    tappedLink != null
  }
  // Keyed on the redraw counter: `screen.grid` is mutated in place by `TerminalPaneViewModel`,
  // which Compose cannot observe on its own - `redraw` is the `State` that stands in for it,
  // exactly as `EditorUiState.sourceRevisions` stands in for a text field Compose does not own.
  val onGridSizeChanged: (IntSize, Size) -> Unit = { measuredGrid, measuredCell ->
    val measuredWidth = measuredCell.width
    val measuredHeight = measuredCell.height
    val cellWidth = measuredWidth.roundToInt()
    val cellHeight = measuredHeight.roundToInt()
    viewModel.resize(measuredGrid, cellWidth, cellHeight)
    cellPx = measuredCell
  }
  val onCopySelection: () -> Unit = { selector.copyInto(copyToClipboard) }
  val onPasteHere: () -> Unit = {
    selector.clear()
    pasteFromClipboard()
  }
  val onHandleHeld: (Boolean) -> Unit = { handleHeld = it }
  val onOpenLink: (String) -> Unit = { link ->
    tappedLink = null
    uriHandler.openUri(link)
  }
  val onDismissLink: () -> Unit = { tappedLink = null }
  val unheldSelection = selection?.takeUnless { handleHeld }
  val toolbarBounds = unheldSelection?.let { span ->
    val local = span.boundsIn(cellPx, screen.columns, state.topRow)
    val placed = local.translate(canvasInsetPx, 0f)
    gestureBox?.rootRectOf(placed)
  }

  Box(
    modifier = Modifier
      .padding(padding)
      .fillMaxSize()
      .consumeWindowInsets(WindowInsets.ime)
      .pointerInput(cellPx) { detectTerminalScrollDrag(onScrollBy) }
      .onGloballyPositioned(onPositioned)
      .pointerInput(cellPx, state.topRow) { detectTerminalLongPress(onLongPress = onLongPress, onTap = onTap) },
  ) {
    key(state.redraw) {
      TerminalCanvas(
        emulator = emulator,
        onGridSizeChanged = onGridSizeChanged,
        modifier = Modifier.fillMaxSize().padding(horizontal = terminalMargin),
        reading = TerminalCanvasReading(topRow = state.topRow, selection = selection),
        advances = glyphAdvances,
      )
    }
    TerminalSelectionToolbar(toolbarBounds, onCopy = onCopySelection, onPaste = onPasteHere)
    TerminalInputField(
      state = inputState,
      onTypedText = viewModel::typeCharacters,
      onEncodedKey = viewModel::type,
      applicationCursorKeys = applicationCursorKeys,
    )
    tappedLink?.let { link -> TerminalLinkPrompt(link, onOpenLink, onDismissLink) }
    selection?.let { span ->
      TerminalSelectionHandles(
        reading = SelectionHandlesReading(
          selection = span,
          cell = cellPx,
          grid = IntSize(screen.columns, screen.rows),
          topRow = state.topRow,
          origin = Offset(canvasInsetPx, 0f),
        ),
        onMoveEnd = selector::moveEnd,
        onHeld = onHandleHeld,
      )
    }
  }
}

/** The dialog a printed address asked for, its confirmation bound to that address. */
@Composable
private fun TerminalLinkPrompt(link: String, onOpenLink: (String) -> Unit, onDismiss: () -> Unit) {
  TerminalOpenLinkDialog(destination = link, onOpen = { onOpenLink(link) }, onDismiss = onDismiss)
}
