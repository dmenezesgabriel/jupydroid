package com.jupydroid.app

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.app.import.SharedNotebook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * [rememberDocumentOpener]'s act: open the asked path, then record it as a recent and checkpoint
 * it when it has none. Both writes are on [AppContainer.applicationScope], so they finish even if
 * the tap that caused them is the last thing the screen does.
 *
 * ```
 * openAndRecord("Notes.ipynb", backStack, openDocuments, appContainer)
 * ```
 */
internal fun openAndRecord(
  path: String,
  backStack: MutableList<NavKey>,
  openDocuments: OpenDocuments,
  appContainer: AppContainer,
) {
  val contributions = appContainer.documentContributions
  backStack.openDocument(path, openDocuments, contributions)
  val spaceId = backStack.enteredSpaceId()
  val ports = appContainer.portsOf(spaceId)
  val recents = ports.recentDocuments
  val checkpoints = ports.documentCheckpoints
  val applicationScope = appContainer.applicationScope
  applicationScope.launch { recents.recordOpening(path) }
  applicationScope.launch { checkpoints.checkpointIfNone(path) }
}

/**
 * [rememberNewTerminal]'s mint, on the screen's own scope rather than the application's: opening a
 * terminal only matters while the screen that asked is there to navigate away from.
 */
internal fun openNewTerminalIn(
  scope: CoroutineScope,
  backStack: MutableList<NavKey>,
  terminalGateway: TerminalGateway,
  cwd: String,
) {
  scope.launch { backStack.openNewTerminal(terminalGateway, cwd) }
}

/**
 * [ImportedNotebookEffect]'s act, testable without Compose: import the shared notebook, open what it
 * landed as, and consume the request - **consumed even when the import refused**, so the intent is
 * not replayed on the next composition.
 *
 * ```
 * backStack.importSharedNotebook(shared, appContainer, openDocument, onConsumed, report)
 * ```
 */
internal suspend fun MutableList<NavKey>.importSharedNotebook(
  shared: SharedNotebook,
  appContainer: AppContainer,
  openDocument: (String) -> Unit,
  onImportConsumed: () -> Unit,
  report: (String) -> Unit,
) {
  val opened = importNotebook(
    shared,
    appContainer::portsOf,
    appContainer.spaceServers,
    appContainer.sharedDocumentReader,
    { message -> report(message) },
  )
  if (opened != null) openDocument(opened)
  onImportConsumed()
}

/** A reporter that shows each message later, on [scope], so the import is not held open by it. */
internal fun SnackbarHostState.showLater(scope: CoroutineScope): (String) -> Unit = { message ->
  scope.launch { showSnackbar(message, duration = SnackbarDuration.Long) }
}
