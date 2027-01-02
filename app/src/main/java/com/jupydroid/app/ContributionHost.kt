package com.jupydroid.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.ui.shell.RichTextMarkdownRenderer
import com.jupydroid.extension.api.SidePanelHost
import com.jupydroid.extension.api.SpaceHarnessInstallerOpener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus

/**
 * What the shell tells an extension's body about where it is drawn, the same for a contributed
 * side panel and a contributed tab, so a chat answers the same in either.
 *
 * ```
 * val host = rememberContributionHost(
 *   appContainer, spacePorts, browsedDirectory, notebookCells, ContributionHostAsks(openDocument, harnessInstaller),
 * )
 * ContributedSidePanel(contribution, host)
 * ```
 */
@Composable
internal fun rememberContributionHost(
  appContainer: AppContainer,
  spacePorts: EnteredSpacePorts,
  browsedDirectory: String,
  notebookCells: OpenNotebookCells,
  asks: ContributionHostAsks,
): SidePanelHost {
  val openDocument = asks.openDocument
  val fileOpener = remember(spacePorts.workspaceFiles, openDocument) {
    EditorWorkspaceFileOpener(
      spacePorts.workspaceFiles,
      appContainer.applicationScope + Dispatchers.Main,
      openDocument,
    )
  }
  return SidePanelHost(
    browsedDirectory,
    spacePorts.extensionServer,
    spacePorts.space.id,
    RichTextMarkdownRenderer,
    notebookCells,
    fileOpener,
    asks.harnessInstaller,
  )
}

/** What a contributed panel's host calls back into the shell: opening a file and the harness pointer. */
internal data class ContributionHostAsks(
  val openDocument: (String) -> Unit,
  val harnessInstaller: SpaceHarnessInstallerOpener,
)
