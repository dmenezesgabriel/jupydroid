package com.jupydroid.app.ui.settings

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.port.AppIconRepository
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.ThemeSettingsRepository
import kotlinx.coroutines.CoroutineScope

/**
 * What the Settings screen is built from: its three persisted-state repositories and the scope its
 * writes outlive the screen on, as one value.
 *
 * [SettingsScreen] took seven parameters - these four collaborators, the one act, the diagnostics
 * view model and its frame's modifier - and the dependency set travels as this setup while the act,
 * the view model and the modifier stay parameters (ADR-0239, ADR-0241).
 *
 * ```
 * SettingsScreen(setup = SettingsScreenSetup(editorSettingsRepository = …, …), onOpenLicences = …)
 * ```
 */
@Immutable
data class SettingsScreenSetup(
  /** Every persisted preference the screen's rows read and write. */
  val editorSettingsRepository: EditorSettingsRepository,
  /** The theme choice the screen's Theme row reads and writes. */
  val themeSettingsRepository: ThemeSettingsRepository,
  /** The launcher-icon choice - the platform's component state behind the port, not a settings file. */
  val appIconRepository: AppIconRepository,
  /** Writes must outlive this screen's own composition - a tap and a navigate-away can race. */
  val applicationScope: CoroutineScope,
)
