package com.jupydroid.app.ui.terminal

import androidx.compose.runtime.Immutable
import com.jupydroid.app.data.fake.FakeTerminalSettingsRepository
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.app.domain.port.TerminalSession
import com.jupydroid.app.domain.port.TerminalSettingsRepository
import com.jupydroid.app.terminal.TerminalPalette
import kotlinx.coroutines.CoroutineScope

/**
 * The collaborators a terminal screen is built from: the session it attaches to, the gateway that
 * reaches the shell, the scope a close outlives its view model on, and the font-size setting.
 *
 * [terminalPaneViewModel] is the one place [TerminalPaneViewModel] is constructed from these, so a
 * dependency the view model gains is added here and not at every screen (ADR-0241).
 *
 * ```
 * TerminalPaneScreen(TerminalPaneScreenSetup(TerminalSession("1"), terminalGateway, applicationScope))
 * ```
 */
@Immutable
data class TerminalPaneScreenSetup(
  val session: TerminalSession,
  val terminalGateway: TerminalGateway,
  val applicationScope: CoroutineScope,
  val terminalSettingsRepository: TerminalSettingsRepository = FakeTerminalSettingsRepository(),
) {
  /** The view model this setup names, drawing in [palette] rather than the dark default. */
  fun terminalPaneViewModel(palette: TerminalPalette): TerminalPaneViewModel = TerminalPaneViewModel(
    session,
    terminalGateway,
    terminalSettingsRepository,
    spec = TerminalEmulatorSpec(palette = palette),
    applicationScope = applicationScope,
  )
}
