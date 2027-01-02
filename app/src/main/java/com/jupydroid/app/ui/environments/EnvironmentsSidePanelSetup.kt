package com.jupydroid.app.ui.environments

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.port.SpaceEnvironmentCreation
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceKernelRegistration
import com.jupydroid.app.domain.port.WorkspaceRepository

/**
 * What one environments panel is built from: its five dependencies, as one value.
 *
 * [EnvironmentsSidePanel] was told seven things - these five, its modifier and its view model - and
 * they travel as this setup while its view model is built from the same five members through
 * [environmentsPanelViewModel], so the call site names each port once (ADR-0241).
 *
 * ```
 * EnvironmentsSidePanel(setup = EnvironmentsSidePanelSetup(spaceId = space.id, …))
 * ```
 */
@Immutable
data class EnvironmentsSidePanelSetup(
  /** The Space's Python environments and the act that writes a spec for one. */
  val spaceEnvironments: SpaceEnvironments,
  /** `jupydroid-env create <project>` - the script's output streamed into the panel. */
  val spaceEnvironmentCreation: SpaceEnvironmentCreation,
  /** The Space's own interpreters and the act that registers one. */
  val spaceKernelRegistration: SpaceKernelRegistration,
  /** The workspace's top-level project folders, which the panel's sections are grouped by. */
  val workspaceRepository: WorkspaceRepository,
  /** The Space the panel belongs to - fixed at construction. */
  val spaceId: String,
) {
  /**
   * The panel's view model, built from the five members that are its constructor.
   *
   * ```
   * val viewModel: EnvironmentsPanelViewModel = viewModel { setup.environmentsPanelViewModel() }
   * ```
   */
  internal fun environmentsPanelViewModel(): EnvironmentsPanelViewModel = EnvironmentsPanelViewModel(
    spaceId,
    spaceEnvironments,
    spaceEnvironmentCreation,
    spaceKernelRegistration,
    workspaceRepository,
  )
}
