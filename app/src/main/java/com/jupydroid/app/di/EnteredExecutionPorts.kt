package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.data.fake.FakeKernelSessions
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeNotebookExporter
import com.jupydroid.app.data.fake.FakeTerminalGateway
import com.jupydroid.app.data.space.ActivityTrackedTerminalGateway
import com.jupydroid.app.domain.model.ActiveTerminals
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.KernelSessionRegistry
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookExporter
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.extension.api.SpaceServerEndpoint

/**
 * The ports one entered Space binds to its own server and kernels.
 *
 * They share the Space's server condition: one [kernelSessionRegistry] joins [kernelGateway] and
 * [kernelSessions], and [space] names the Space every kernel call reaches.
 */
data class EnteredExecutionPorts(
  /** The Space these ports serve - what every kernel call names, so none of them names base by default. */
  val space: Space = BASE_SPACE,
  /**
   * One registry for [kernelGateway] and [kernelSessions] and for no other Space's: a stopped
   * server's sessions port ends everything its registry holds (`BaseSpaceKernelSessions.running`),
   * so a registry shared across Spaces would end base's sessions when Thesis's were asked for.
   * Not a `val`: it is the pair's joint plumbing, not a port.
   */
  val kernelSessionRegistry: KernelSessionRegistry = KernelSessionRegistry(),
  /** This Space's kernels, on its own `jupyter_server`. */
  val kernelGateway: KernelGateway = FakeKernelGateway(kernelSessionRegistry),
  /** The Running panel's port - the sessions this Space's server holds, and `ended` for those that stop. */
  val kernelSessions: KernelSessions = FakeKernelSessions(kernelSessionRegistry),
  /** This Space's kernelspec catalogue - `GET api/kernelspecs` while it runs, the specs on its disk while not. */
  val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
  /** DAP over the same kernel session's control channel. */
  val kernelDebugger: KernelDebugger = FakeKernelDebugger(),
  /** `notebook:export-to-format`, over this Space's own nbconvert, which resolves paths in its root. */
  val notebookExporter: NotebookExporter = FakeNotebookExporter(),
  /**
   * This Space's `jupyter_server` as an extension reaches it (ADR-0104), or null where the Space has
   * none to run - which an extension answers with its own fakes.
   */
  val extensionServer: SpaceServerEndpoint? = null,
  /**
   * This Space's shells, on its own `jupyter_server`. Its fake echoes what is typed, so the terminal
   * screen composes and takes input on a device with no Space; only the shell is missing.
   */
  val terminalGateway: TerminalGateway = FakeTerminalGateway(),
  /**
   * The app's one count of open shells, across every Space - what `IdleServerStopper` reads, so a
   * shell open in any Space keeps the app from being left idle. Not a `val`, like
   * [kernelSessionRegistry]: plumbing for [terminalGateway], not a port.
   */
  val activeTerminals: ActiveTerminals = ActiveTerminals(),
) {
  /**
   * `terminal:create-new`, which JupyterLab adds to `'main'` as a `MainAreaWidget` rather than to a
   * panel (`packages/terminal-extension/src/index.ts:523-524`) - counted under [space], since every
   * Space's server names its first shell `"1"` (`ActiveTerminals`).
   */
  fun trackedTerminalGateway(): TerminalGateway =
    ActivityTrackedTerminalGateway(terminalGateway, activeTerminals, space.id)
}
