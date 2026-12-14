package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jupydroid.app.domain.port.SteppingCommand
import com.jupydroid.extension.api.KeyRowPublished

/**
 * Which bar the notebook has along its bottom edge - one of two, or none.
 *
 * The mirror of [EditorTopBars], split out of [EditorScreen] for the same reason and by the same
 * gate: detekt counted the branches, and the wiring of the contextual bars is a decision of its own
 * while the screen below it is about a document and its panes. [editorBottomBar] owns the *rule*;
 * this owns what each bar is given.
 *
 * It takes the [viewModel] rather than twenty callbacks, exactly as [EditorTopBars] does and for
 * the reason stated there: this is the screen's own wiring lifted out whole, and a callback per
 * control would be a second copy of [EditorScreen]'s parameter list to keep in step. What the bar
 * is *told* travels as one [EditorBottomReading] and the two acts stay parameters (ADR-0239).
 */
@Composable
internal fun EditorBottomBars(
  reading: EditorBottomReading,
  viewModel: EditorViewModel,
  /** `notebook:close-and-shutdown`'s second half; the shutdown is the first. */
  onBack: () -> Unit,
  /** `notebook:create-console` - see [notebookKernelCommands]. */
  onOpenConsole: (NotebookKernelSession) -> Unit = {},
) {
  // Read back into the names the body below uses: `reading.state.selecting` and its neighbours are
  // two links each, which the one-link rule refuses, and a four-entry destructuring is one over
  // detekt's three.
  val state = reading.state
  val editorSettings = reading.settings
  val cellInput = reading.input
  val twoPane = reading.twoPane
  // Held here rather than inside [DebuggerBottomBar] itself: a real step's own DAP shape sends
  // `Continued` before the next `Stopped` (`NotebookDebuggerStopTest.watchForStopClearsOnAContinuedEvent`),
  // so `state.stoppedAt` is genuinely null for the width of that round trip and [editorBottomBar]
  // answers something other than DEBUGGER for exactly one recomposition - tearing down
  // [DebuggerBottomBar] and, with it, a `remember` owned there. [EditorBottomBars] itself never
  // leaves composition, so a toggle held here survives the same step that closed it when it lived
  // one level down - caught live on the tablet, not guessed.
  var variablesOpen by remember { mutableStateOf(false) }
  // The history pair's callbacks, named here rather than written inside the row's own arguments:
  // both read the *field* rather than the notebook, for [CellEditorText]'s reason - an edit reaches
  // the model on a 150ms debounce, so the model can be behind what the user is looking at.
  // `focusedText` is null between a cell losing focus and the mode leaving EDIT, and a tap in that
  // frame does nothing.
  val recallPrevious: () -> Unit = {
    cellInput.focusedText?.let { typed -> viewModel.kernel.history.recallPrevious(typed, cellInput::replaceAll) }
  }
  val recallNext: () -> Unit = {
    cellInput.focusedText?.let { typed -> viewModel.kernel.history.recallNext(typed, cellInput::replaceAll) }
  }
  when (
    editorBottomBar(
      state.selecting,
      state.mode,
      state.search != null,
      state.stoppedAt != null,
      editorSettings.symbolRowShown,
    )
  ) {
    EditorBottomBar.NONE -> Unit
    EditorBottomBar.DEBUGGER -> DebuggerBottomBar(
      state = state,
      viewModel = viewModel,
      twoPane = twoPane,
      variablesOpen = variablesOpen,
      onToggleVariables = { variablesOpen = !variablesOpen },
    )
    // Published to the window rather than drawn in this bar, so at two panes it spans the window
    // and not only the notebook pane - see [KeyRowPublished].
    EditorBottomBar.SYMBOLS -> KeyRowPublished {
      SymbolRow(
        input = cellInput,
        accessKernelHistory = editorSettings.accessKernelHistory,
        onRecallPreviousEntry = recallPrevious,
        onRecallNextEntry = recallNext,
      )
    }
    EditorBottomBar.KERNEL -> NotebookBar(
      busy = state.runningCellId != null,
      // Everything the bar draws and everything behind its `⋮`, wired where the kernel
      // indicator's copy is wired too - see [notebookKernelCommands].
      commands = notebookKernelCommands(state, viewModel, onBack, onOpenConsole),
    )
  }
}

/**
 * [DebuggerControlBar] and, while [variablesOpen], [DebuggerVariablesSheet] docked directly above
 * it - the one-pane adaptation of
 * [DebuggerSidePanel][com.jupydroid.app.ui.shell.DebuggerSidePanel]. The toggle itself is null on
 * a two-pane window: the side panel already shows this, and a second way to see the same stop
 * would be redundant chrome, not a convenience.
 *
 * [variablesOpen] is hoisted from [EditorBottomBars] rather than owned here - see that function's
 * own comment for why a `remember` at this level does not survive a step.
 */
@Composable
private fun DebuggerBottomBar(
  state: EditorUiState,
  viewModel: EditorViewModel,
  twoPane: Boolean,
  variablesOpen: Boolean,
  onToggleVariables: () -> Unit,
) {
  val asks = remember(viewModel, onToggleVariables, twoPane) {
    DebuggerControlAsks(
      onContinue = { viewModel.kernel.step(SteppingCommand.CONTINUE) },
      onNext = { viewModel.kernel.step(SteppingCommand.NEXT) },
      onStepIn = { viewModel.kernel.step(SteppingCommand.STEP_IN) },
      onStepOut = { viewModel.kernel.step(SteppingCommand.STEP_OUT) },
      onTerminate = {
        viewModel.debugger.clearStop()
        viewModel.kernel.restart()
      },
      onToggleVariables = onToggleVariables.takeIf { !twoPane },
    )
  }
  Column {
    if (!twoPane && variablesOpen) {
      DebuggerVariablesSheet(
        stack = state.debugStack,
        onExpand = viewModel.debugger::expand,
        onSelectFrame = viewModel.debugger::selectFrame,
        onEvaluate = viewModel.debugger::evaluate,
      )
    }
    DebuggerControlBar(stepping = state.stepping, asks = asks)
  }
}
