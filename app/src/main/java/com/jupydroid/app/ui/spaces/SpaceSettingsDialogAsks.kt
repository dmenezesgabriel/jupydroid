package com.jupydroid.app.ui.spaces

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.SpaceSettings

/**
 * What one Space's settings dialog asks its caller: saving the edited settings, dismissing, and the
 * four catalog and environment acts, as one value.
 *
 * [SpaceSettingsDialog] took these six acts beside its reading. They are a value of their own
 * because a new reading does not arrive with a new act, and because the caller already holds the
 * view models and state they act on (ADR-0245, ADR-0246).
 *
 * **Values only, and every act a caller already holds**, so two wirings of one dialog compare
 * equal. The four acts with a default are the ones a caller may leave unwired, and each default is
 * one no-op value.
 *
 * ```
 * SpaceSettingsDialog(reading = …, asks = SpaceSettingsDialogAsks(onSave = { … }, onDismiss = { … }))
 * ```
 */
@Immutable
data class SpaceSettingsDialogAsks(
  /** Hands the edited settings to the Space's record. */
  val onSave: (SpaceSettings) -> Unit,
  /** Closes the dialog without saving. */
  val onDismiss: () -> Unit,
  /** Hands a workspace environment's path to the registration act at once rather than on Save. */
  val onRegister: (String) -> Unit = {},
  /** Hands a catalog harness to `CatalogInstallsViewModel.install`. */
  val onHarnessInstall: (CatalogEntry) -> Unit = {},
  /** Hands a catalog shell to the same port's `install`. */
  val onShellInstall: (CatalogEntry) -> Unit = {},
  /** Hands a catalog tool to the same port's `install`. */
  val onToolInstall: (CatalogEntry) -> Unit = {},
)
