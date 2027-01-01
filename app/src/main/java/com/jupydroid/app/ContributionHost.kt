package com.jupydroid.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.ui.shell.RichTextMarkdownRenderer
import com.jupydroid.extension.api.SidePanelHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus

/**
 * What the shell tells an extension's body about where it is drawn, the same for a contributed
 * side panel and a contributed tab, so a chat answers the same in either.
 *
 * ```
 * val host = rememberContributionHost(
 *   appContainer, spacePorts,
 *   ContributionHostSources(browsedDirectory, notebookCells, openDocument, harnessInstaller),
 * )
 * ContributedSidePanel(contribution, host)
 * ```
 */
@Composable
internal fun rememberContributionHost(
  appContainer: AppContainer,
  spacePorts: EnteredSpacePorts,
  sources: ContributionHostSources,
): SidePanelHost {
  val fileOpener = remember(spacePorts.workspaceFiles, sources.openDocument) {
    EditorWorkspaceFileOpener(
      spacePorts.workspaceFiles,
      appContainer.applicationScope + Dispatchers.Main,
      sources.openDocument,
    )
  }
  return SidePanelHost(
    sources.browsedDirectory,
    spacePorts.extensionServer,
    spacePorts.space.id,
    RichTextMarkdownRenderer,
    sources.notebookCells,
    fileOpener,
    sources.harnessInstaller,
  )
}
