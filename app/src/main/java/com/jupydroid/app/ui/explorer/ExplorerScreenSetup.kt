package com.jupydroid.app.ui.explorer

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.RecentDocumentsRepository
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository

/**
 * The collaborators the browser is built from: the workspace it lists and changes, the notebook a new
 * one is made by, the Space's kernel catalogue, the recents it shows and where their collapse lives.
 *
 * [explorerViewModel] and [recentsViewModel] are the only places their view models are constructed from
 * these, so a collaborator a view model gains is added here and not at every screen (ADR-0241).
 *
 * ```
 * ExplorerScreen(
 *   setup = ExplorerScreenSetup(
 *     workspaceRepository, workspaceFiles, notebookRepository, kernelSpecs, space, recents, settings,
 *   ),
 *   asks = ExplorerScreenAsks(onOpenFile = { file -> openDocument(file.path) }),
 * )
 * ```
 */
@Immutable
data class ExplorerScreenSetup(
  val workspaceRepository: WorkspaceRepository,
  val workspaceFiles: WorkspaceFiles,
  val notebookRepository: NotebookRepository,
  /** The entered Space's kernelspec catalogue, asked for the default a new notebook records. */
  val kernelSpecs: KernelSpecs,
  /** The entered Space. */
  val space: Space,
  val recentDocuments: RecentDocumentsRepository,
  /**
   * Where the Recents section's collapse lives between launches - the reference stores a view's
   * `collapsed` on every change (`viewContainerModel.ts:456-461`), so this is parity rather than a
   * convenience.
   */
  val explorerSettings: ExplorerSettingsRepository,
) {
  /** The browser's view model, listing the workspace from its root. */
  fun explorerViewModel(): ExplorerViewModel =
    ExplorerViewModel(workspaceRepository, workspaceFiles, notebookRepository, kernelSpecs, space)

  /** The Recents section's view model, over the recents and the collapse this setup names. */
  fun recentsViewModel(): RecentsViewModel = RecentsViewModel(recentDocuments, explorerSettings)
}
