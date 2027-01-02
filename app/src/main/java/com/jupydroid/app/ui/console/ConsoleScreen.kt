package com.jupydroid.app.ui.console

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.theme.editorPalette
import com.jupydroid.app.ui.editor.ExecutionStatus
import com.jupydroid.app.ui.editor.WorkspaceLinkAsks
import com.jupydroid.app.ui.editor.WorkspaceLinksFollowed

/**
 * The Console's own screen: [ConsoleTranscript] above, [ConsoleInputRow]
 * docked below, under a bar carrying only actions ([ConsoleActionsMenu]'s `Clear`) - the name
 * is the tab's now, the way the reference keeps no title panel under a tab strip.
 *
 * No navigation yet - [viewModel] is handed in whole rather than built here, the same split
 * [TerminalPaneScreen][com.jupydroid.app.ui.terminal.TerminalPaneScreen] draws between the screen
 * and its own factory default. Which kernel session it shares, and where a tap actually opens one,
 * are this sub-step's own two followers.
 *
 * A link in an output that names a workspace file - a traceback's `~/mod.py:1` - opens it from
 * here, as it does from a notebook, and a link to nothing is said on this screen's snackbar.
 *
 * ```kotlin
 * ConsoleScreen(consoleViewModel, ConsoleScreenSetup(editorSettings, "nb.ipynb", workspace), asks)
 * ```
 */
@Composable
fun ConsoleScreen(
  viewModel: ConsoleViewModel,
  /** The editor settings, the session path and the workspace links are followed in. */
  setup: ConsoleScreenSetup,
  /** Opening a document and browsing to a folder; a Console has no headings to land on. */
  asks: WorkspaceLinkAsks,
  modifier: Modifier = Modifier,
) {
  val (editorSettingsRepository, sessionPath, workspaceRepository) = setup
  val entries by viewModel.entries.collectAsStateWithLifecycle()
  val running = entries.lastOrNull()?.status == ExecutionStatus.RUNNING
  // The universal toggle's own scope: the notebook's cells, the file editor and this field all
  // read the same pair, where this row used to compose `CodeCellField`'s defaults instead.
  val editorSettings by editorSettingsRepository.observeSettings()
    .collectAsStateWithLifecycle(EditorSettings())
  val linkMisses = remember { SnackbarHostState() }
  val input = ConsoleInputReading(
    running = running,
    autoClosingBrackets = editorSettings.autoClosingBrackets,
    indentUnit = editorSettings.indentUnit,
    symbolRowShown = editorSettings.symbolRowShown,
  )

  WorkspaceLinksFollowed(sessionPath, workspaceRepository, asks, linkMisses) {
    ConsoleScaffold(viewModel, entries, input, linkMisses, modifier)
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConsoleScaffold(
  viewModel: ConsoleViewModel,
  entries: List<ConsoleEntry>,
  input: ConsoleInputReading,
  linkMisses: SnackbarHostState,
  modifier: Modifier,
) {
  // The view model's own acts, remembered so the row's holder is one value across recompositions.
  val inputAsks = remember(viewModel) {
    ConsoleInputAsks(
      onSubmit = viewModel::submit,
      onSourceEdited = viewModel::inputEdited,
      onRecallPreviousEntry = viewModel::recallPreviousEntry,
      onRecallNextEntry = viewModel::recallNextEntry,
    )
  }
  Scaffold(
    modifier = modifier.fillMaxSize(),
    snackbarHost = { SnackbarHost(linkMisses) },
    // The document's own background, not a Material role - the rule every other
    // document screen in this tree already follows.
    containerColor = editorPalette.editorBackground,
    topBar = {
      TopAppBar(
        // The tab above names this Console - both references keep it a distinct widget kind
        // rather than a title row inside the document (a separate tab kind in JupyterLab, a
        // separate document type in VS Code's Interactive Window), so nothing here repeats it.
        title = {},
        // No navigation icon - leaving is the strip's own act, and the arrow there names the
        // destination itself (`upDestinationLabel`), which is the same fix carried up a level:
        // a bare "Back" label here kept reaching the system navigation bar's own button in
        // `uiautomator` dumps.
        actions = {
          ConsoleActionsMenu(onClear = viewModel::clear, onInterrupt = viewModel::interrupt, running = input.running)
        },
      )
    },
    bottomBar = {
      Column(modifier = Modifier.fillMaxWidth()) {
        // Separates the live input from the scrolled-back transcript above it - the reference's
        // own `.jp-CodeConsole-input` box-shadow (`packages/console/style/base.css:79-89`, "matches
        // the box shadow on the notebook toolbar"), adapted to a border since this app already
        // prefers one over an inset shadow Compose cannot draw (`CellEditorBox.kt`'s own reasoning).
        HorizontalDivider()
        ConsoleInputRow(
          state = viewModel.input,
          reading = input,
          asks = inputAsks,
          // `TerminalExtraKeysRow`'s own rule: the bar docked below the content owns the
          // keyboard's inset, so `Scaffold`'s own `padding` already reflects it and the content
          // area does not pay for it twice.
          modifier = Modifier.fillMaxWidth().imePadding().navigationBarsPadding(),
        )
      }
    },
  ) { padding ->
    ConsoleTranscript(
      entries = entries,
      onAnswerInput = viewModel::answerInput,
      modifier = Modifier.padding(padding).fillMaxSize(),
    )
  }
}
