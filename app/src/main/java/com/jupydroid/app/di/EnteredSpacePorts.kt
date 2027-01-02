package com.jupydroid.app.di

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.DocumentCheckpoints
import com.jupydroid.app.domain.port.DocumentSharer
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookExporter
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.RecentDocumentsRepository
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.domain.port.WorkspaceSearcher
import com.jupydroid.app.domain.port.WorkspaceWatcher
import com.jupydroid.extension.api.SpaceServerEndpoint

/**
 * The ports one entered Space binds, built for that Space alone and never pointed at another.
 *
 * VS Code rebuilds the window when a workspace is entered, so every window-scoped service serves
 * exactly one workspace (`vscode@3f3380c`, `enterWorkspace` in
 * `src/vs/workbench/services/workspaces/electron-browser/workspaceEditingService.ts`). Several
 * Spaces run at once here (ADR-0075), so the same rule takes the shape of one set per Space, which
 * [AppContainer.portsOf] caches for the process. This class groups
 * existing ports and is not a port of its own.
 *
 * ```
 * EnteredSpacePorts(
 *   workspace = EnteredWorkspacePorts(notebookRepository = DiskNotebookRepository(workspace)),
 *   execution = EnteredExecutionPorts(space = space),
 * )
 * ```
 */
class EnteredSpacePorts(
  /** The ports bound to the Space's workspace tree. */
  val workspace: EnteredWorkspacePorts = EnteredWorkspacePorts(),
  /** The ports bound to the Space's own server and kernels. */
  val execution: EnteredExecutionPorts = EnteredExecutionPorts(),
) {
  val notebookRepository: NotebookRepository get() = workspace.notebookRepository
  val workspaceRepository: WorkspaceRepository get() = workspace.workspaceRepository
  val workspaceFiles: WorkspaceFiles get() = workspace.workspaceFiles
  val workspaceSearcher: WorkspaceSearcher get() = workspace.workspaceSearcher
  val workspaceWatcher: WorkspaceWatcher get() = workspace.workspaceWatcher
  val documentCheckpoints: DocumentCheckpoints get() = workspace.documentCheckpoints
  val recentDocuments: RecentDocumentsRepository get() = workspace.recentDocuments
  val documentSharer: DocumentSharer get() = workspace.documentSharer
  val space: Space get() = execution.space
  val kernelGateway: KernelGateway get() = execution.kernelGateway
  val kernelSessions: KernelSessions get() = execution.kernelSessions
  val kernelSpecs: KernelSpecs get() = execution.kernelSpecs
  val kernelDebugger: KernelDebugger get() = execution.kernelDebugger
  val notebookExporter: NotebookExporter get() = execution.notebookExporter
  val extensionServer: SpaceServerEndpoint? get() = execution.extensionServer

  /**
   * `terminal:create-new`, which JupyterLab adds to `'main'` as a `MainAreaWidget` rather than to a
   * panel (`packages/terminal-extension/src/index.ts:523-524`) - counted under [space], since every
   * Space's server names its first shell `"1"` (`ActiveTerminals`).
   */
  val terminalGateway: TerminalGateway = execution.trackedTerminalGateway()
}
