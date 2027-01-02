package com.jupydroid.app.ui.spaces

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.TerminalShell

/**
 * What one Space's settings dialog draws: the Space, its environments and kernel choices, the last
 * refusal, its three install catalogs and what an image replacement still has to re-add, as one
 * value.
 *
 * [SpaceSettingsDialog] took fifteen parameters - these nine readings and its six acts - and the
 * readings travel as this value while the acts stay parameters (ADR-0245).
 *
 * ```
 * SpaceSettingsDialog(reading = SpaceSettingsDialogReading(space = space, …), asks = …)
 * ```
 */
@Immutable
data class SpaceSettingsDialogReading(
  /** The Space whose record the dialog edits. */
  val space: SpaceConfig,
  /** What the Space's workspace holds, null while they are being read. */
  val environments: List<PythonEnvironment>? = null,
  /** The kernelspecs on the Space's disk, null while they are being read. */
  val kernelChoices: List<KernelSpec>? = null,
  /** The last refusal Settings' own acts met. */
  val refusal: String? = null,
  /** The harnesses section's live state, null where the surface has no `SpaceShell` to probe with. */
  val harnesses: CatalogInstallsState? = null,
  /** The catalog shells the shells probe answered Installed for, null while they are read. */
  val shellChoices: List<TerminalShell>? = null,
  /** The shells section's own live state. */
  val shells: CatalogInstallsState? = null,
  /** The terminal tools section's live state. */
  val tools: CatalogInstallsState? = null,
  /** What this Space's last update still has to re-add, above the install sections. */
  val restorePending: PendingRestoreState = PendingRestoreState(),
  /** Open scrolled to the Harnesses section, for the Chat no-harness pointer. */
  val startAtHarnesses: Boolean = false,
)
