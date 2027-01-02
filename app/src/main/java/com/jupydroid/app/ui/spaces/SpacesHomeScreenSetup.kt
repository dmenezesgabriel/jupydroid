package com.jupydroid.app.ui.spaces

import androidx.compose.runtime.Immutable
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceServers
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceSizes

/**
 * What the Spaces home screen is built from: its eight ports and dependencies, as one value.
 *
 * [SpacesHomeScreen] took fifteen parameters - these eight collaborators, its one act, its five
 * view models and its frame's modifier - and the collaborators travel as this setup while the act,
 * the view models and the modifier stay parameters (ADR-0245, ADR-0241). The five view models are
 * built from the same members through this setup, so the call site names each port once.
 *
 * ```
 * SpacesHomeScreen(setup = SpacesHomeScreenSetup(spaceRepository = container.spaceRepository, …), onOpen = …)
 * ```
 */
@Immutable
data class SpacesHomeScreenSetup(
  /** Every Space on the device, listed on open and changed by the row and name-dialog acts. */
  val spaceRepository: SpaceRepository,
  /** Whether each Space's server is running, and the Run and Stop acts. */
  val spaceServers: SpaceServers,
  /** Each Space's Python environments, read when its Settings dialog opens. */
  val spaceEnvironments: SpaceEnvironments,
  /** A stopped Space's kernelspecs, read when its Settings dialog opens. */
  val stoppedKernelSpecs: KernelSpecs,
  /** How big each Space's tree is, read on demand and drawn on its row (ADR-0204). */
  val spaceSizes: SpaceSizes,
  /** The Space's shell, used by the catalog and pending-restore probes. */
  val spaceShell: SpaceShell,
  /** The shipped install scripts the three catalog sections show and run. */
  val installScripts: InstallScripts,
  /** The app's language server, so a Space's Stop ends the `pylsp` it started too (ADR-0199). */
  val languageServer: LanguageServerPort = FakeLanguageServerPort(),
  /** A Space whose Settings at Harnesses a previous screen asked for, consumed once opened. */
  val requestedSpaceSettings: String? = null,
) {
  /** The Spaces view model, built from the six members that are its constructor. */
  internal fun spacesViewModel(): SpacesViewModel =
    SpacesViewModel(spaceRepository, spaceServers, spaceEnvironments, stoppedKernelSpecs, spaceSizes, languageServer)

  /** The harnesses catalog view model, keyed apart from the shells one by its catalog. */
  internal fun harnessesViewModel(): CatalogInstallsViewModel =
    CatalogInstallsViewModel(spaceShell, installScripts, CHAT_HARNESS_CATALOG)

  /** The terminal shells catalog view model, with the key the screen's own `viewModel` call uses. */
  internal fun shellsViewModel(): CatalogInstallsViewModel =
    CatalogInstallsViewModel(spaceShell, installScripts, TERMINAL_SHELL_CATALOG)

  /** The terminal tools catalog view model, with the key the screen's own `viewModel` call uses. */
  internal fun toolsViewModel(): CatalogInstallsViewModel =
    CatalogInstallsViewModel(spaceShell, installScripts, TERMINAL_TOOL_CATALOG)

  /** What an image replacement still has to re-add, read out of the Space's own record. */
  internal fun pendingRestoreViewModel(): PendingRestoreViewModel = PendingRestoreViewModel(spaceShell)
}
