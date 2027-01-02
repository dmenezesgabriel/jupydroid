package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.checkpointSaved
import com.jupydroid.app.closeMainAreaTab
import com.jupydroid.app.documentIn
import com.jupydroid.app.domain.port.FileNameTakenException
import com.jupydroid.app.liveDocumentPath
import com.jupydroid.app.ui.OverwriteFileDialog
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.MarginedAlertDialog
import com.jupydroid.extension.api.RenameFileDialog
import kotlinx.coroutines.launch

/**
 * A detail entry drawn the way the reference's main area is drawn: `lm-DockPanel-tabBar` across
 * the top, the document beneath it.
 *
 * **The strip lives inside the entry, not beside `NavDisplay`**, because `ListDetailSceneStrategy`
 * is what knows where the detail pane is - at two panes it is the right half and at one it is the
 * whole window, and only the entry's own content lands in both places without the shell measuring
 * the layout twice. Every detail entry wraps itself in this, which is also what makes
 * "Launcher/Settings/Terminal/Console are tabs too" free: they are already entries on the stack,
 * and the stack is the strip's model.
 *
 * The reference draws the strip at every width - `single-document` mode was read and rejected on
 * that ground - so no `twoPane` branch exists here.
 *
 * [TabbedDocumentPaneSetup.tabs] is the strip's own order - **opening order**, not the stack's:
 * `activateById` changes which widget is current and never moves a tab, so a click must not
 * reorder the row even though the stack itself promoted the entry for the scene to draw it.
 *
 * ```
 * TabbedDocumentPane(setup = TabbedDocumentPaneSetup(tabs = tabs, …), asks = TabbedDocumentPaneAsks(…)) { … }
 * ```
 *
 * @param setup the stack, the open documents, the tab order and the workspace collaborators.
 * @param asks the four acts a close, a leave, an open or a side-panel move reports.
 */
@Composable
fun TabbedDocumentPane(
  setup: TabbedDocumentPaneSetup,
  asks: TabbedDocumentPaneAsks,
  /**
   * The document, handed the tab's `docmanager:save-as` so a screen inside it - the notebook's
   * `Ctrl`+`Shift`+`S` - reaches the same dialog the strip's Save As… opens. One lambda, because
   * the ask is one act whoever raises it.
   */
  content: @Composable (saveTabAs: (NavKey) -> Unit) -> Unit,
) {
  val backStack = setup.backStack
  val openDocuments = setup.openDocuments
  val openDocumentPaths = setup.openDocumentPaths
  val tabs = setup.tabs
  val liveTabTitles = setup.liveTabTitles
  val workspaceRepository = setup.workspaceRepository
  val workspaceFiles = setup.workspaceFiles
  val twoPane = setup.twoPane
  val documentCheckpoints = setup.documentCheckpoints
  val documentContributions = setup.documentContributions
  val onCloseTab = asks.onCloseTab
  val onLeaveWorkspace = asks.onLeaveWorkspace
  val onOpenDocument = asks.onOpenDocument
  val onShowSidePanel = asks.onShowSidePanel
  // The tab a rename is being asked over - held here rather than inside a tab so the dialog
  // outlives that tab's recomposition (its own long-press is what opened the ask).
  var renaming by remember { mutableStateOf<PendingTabRename?>(null) }
  // The rename the repository refused - `renameFile`'s 409 becomes `shouldOverwrite`, the dialog
  // below, and only then `overwrite` (`packages/docmanager/src/dialogs.ts`).
  var overwriting by remember { mutableStateOf<TakenTabName?>(null) }
  // Why the disk refused a rename or an overwrite, until the user has read it.
  var refusal by remember { mutableStateOf<String?>(null) }
  val scope = rememberCoroutineScope()
  // The copy holds the edits now, so the old tab drops them unwritten and closes without the dirty
  // ask - its file keeps what was last saved, as `closeFile` leaves it in the reference.
  val saveAs = rememberTabSaveAs(workspaceRepository) { key, document, copy ->
    document.discardChanges()
    backStack.closeMainAreaTab(key, tabs)
    scope.launch { documentCheckpoints.checkpointSaved(copy) }
    onOpenDocument(copy)
  }
  val revertToCheckpoint = rememberTabRevertToCheckpoint(documentCheckpoints)
  // `docmanager:save-as` on a key, shared by the strip's menu and the `content` lambda - a
  // notebook's own Ctrl+Shift+S climbs out through it to the same dialog.
  val saveTabAs: (NavKey) -> Unit = { key -> key.documentIn(openDocuments)?.let { saveAs(key, it) } }
  // The strip closes the deleted tab itself, on top or beneath, as `deleteWidgets` disposes every
  // widget on the file: a screen beneath the top is not composed to hear its file go.
  val duplicate = rememberTabDuplicate(workspaceFiles)
  val delete = rememberTabDelete(workspaceFiles) { key, document ->
    document.discardChanges()
    backStack.closeMainAreaTab(key, tabs)
  }
  // The strip's callbacks are named at the function's own level: written in its argument list they
  // sat one level down, where each `let` or `launch` inside them went past the limit
  // (`principle-flat-methods`).
  val renameTab: (NavKey) -> Unit = { key ->
    val path = key.documentIn(openDocuments)?.path ?: key.liveDocumentPath(openDocumentPaths)
    path?.let { renaming = PendingTabRename(key, it) }
  }
  val revertTab: (NavKey) -> Unit = { key -> key.documentIn(openDocuments)?.let(revertToCheckpoint) }
  val duplicateTab: (NavKey) -> Unit = { key -> key.documentIn(openDocuments)?.let(duplicate) }
  val deleteTab: (NavKey) -> Unit = { key -> key.documentIn(openDocuments)?.let { delete(key, it) } }
  val checkpointOnSaved: (OpenDocument) -> Unit = { document ->
    scope.launch { documentCheckpoints.checkpointSaved(document.path) }
  }
  // `renameFile`'s 409 becomes a taken name, and only then an overwrite (`packages/docmanager/src/dialogs.ts`).
  val answerRenameFailure: (PendingTabRename, String, Throwable) -> Unit = { pending, name, failure ->
    val taken = failure as? FileNameTakenException
    if (taken != null) overwriting = TakenTabName(pending.key, pending.path, name)
    if (taken == null) refusal = failure.message ?: "could not rename '${pending.path}' to '$name'"
  }

  // `context.rename` - the contents layer, so the document adopts through its own
  // `WorkspaceChange.Renamed` listener whichever kind it is, on screen or not.
  suspend fun renameNow(pending: PendingTabRename, name: String) {
    val outcome = runCatching { workspaceFiles.rename(pending.path, name) }
    outcome.onSuccess { moved -> openDocumentPaths[pending.key] = moved }
    outcome.onFailure { failure -> answerRenameFailure(pending, name, failure) }
  }
  val renameTo: (PendingTabRename, String) -> Unit = { pending, name ->
    renaming = null
    scope.launch { renameNow(pending, name) }
  }
  suspend fun overwriteNow(taken: TakenTabName) {
    val outcome = runCatching { workspaceFiles.overwrite(taken.path, taken.name) }
    outcome.onSuccess { openDocumentPaths[taken.key] = it }
    outcome.onFailure { refusal = it.message ?: "could not overwrite '${taken.name}' with '${taken.path}'" }
  }
  val overwriteTo: (TakenTabName) -> Unit = { taken ->
    overwriting = null
    scope.launch { overwriteNow(taken) }
  }

  val stripAsks = remember(setup, asks) {
    MainAreaTabStripAsks(
      onCloseTab = onCloseTab,
      onLeaveWorkspace = onLeaveWorkspace,
      onShowSidePanel = onShowSidePanel,
      onRenameTab = renameTab,
      onSaveTabAs = saveTabAs,
      onRevertTab = revertTab,
      onDuplicateTab = duplicateTab,
      onDeleteTab = deleteTab,
      onSaved = checkpointOnSaved,
    )
  }

  Column(modifier = Modifier.fillMaxSize()) {
    MainAreaTabStrip(
      reading = MainAreaTabStripReading(
        backStack = backStack,
        openDocuments = openDocuments,
        liveDocumentPaths = openDocumentPaths,
        liveTabTitles = liveTabTitles,
        tabs = tabs,
        twoPane = twoPane,
        documentContributions = documentContributions,
      ),
      asks = stripAsks,
    )
    // The strip's `windowInsetsPadding` consumes for the strip's own children, never for this
    // sibling, so a document below it read the status bar's inset a second time and began that
    // far under the strip. Only the top is taken: the document still pads a cutout at its sides.
    // Pinned by `TabbedDocumentPaneInsetsTest`.
    Box(
      modifier = Modifier
        .weight(1f)
        .consumeWindowInsets(TopAppBarDefaults.windowInsets.only(WindowInsetsSides.Top)),
    ) { content(saveTabAs) }
  }

  // `docmanager:rename` (`docmanager-extension/schema/plugin.json:75`, bound to the tab's own
  // node through `data-type="document-title"`): the reference's Rename File dialog, stem selected
  // and the same `isValidFileName` rule - the dialog is shared with the browser's row rename for
  // exactly the reason JupyterLab shares `DocumentManagerDialogs.rename`.
  renaming?.let { pending ->
    RenameFileDialog(
      currentTitle = pending.path.substringAfterLast('/'),
      heading = "Rename file",
      onConfirm = { name -> renameTo(pending, name) },
      onDismiss = { renaming = null },
    )
  }

  overwriting?.let { taken ->
    OverwriteFileDialog(
      name = taken.name,
      onOverwrite = { overwriteTo(taken) },
      onDismiss = { overwriting = null },
    )
  }

  // The browser's answer, not the tab's: `_doRename` shows every refusal but the user's own cancel
  // as `showErrorMessage('Rename Error', error)` (jupyterlab@7f0e690
  // packages/filebrowser/src/listing.ts), while `context.rename` lets the tab's refusal reach the
  // console alone - which, on a device, is silence.
  RenameRefusalDialog(message = refusal, onDismiss = { refusal = null })
}

/** The rename the disk refused, until the user has read it. */
@Composable
private fun RenameRefusalDialog(message: String?, onDismiss: () -> Unit) {
  if (message == null) return
  MarginedAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Rename Error") },
    text = { Text(message) },
    confirmButton = { FocusRingTextButton(onClick = onDismiss) { Text("OK") } },
  )
}

/** The tab being renamed and where it lives now - the live path, so the dialog names it. */
private class PendingTabRename(val key: NavKey, val path: String)

/** The rename the repository refused for a taken name - the key retitled on overwrite, the path tried, the name. */
private class TakenTabName(val key: NavKey, val path: String, val name: String)

/**
 * The strip's own height - between JupyterLab's 26px and VS Code's 35px. A control in the strip reserves this,
 * not Material's 48dp (ADR-0142).
 */
internal val TAB_HEIGHT = 32.dp

/** `tab.activeBorderTop`'s 2px, and `--jp-private-horizontal-tab-active-top-border` beside it. */
internal val ACTIVE_EDGE = 2.dp
