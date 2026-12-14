package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.RunningTab
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.extension.api.DocumentContribution

/**
 * What one running panel is built from: its five readings, as one value.
 *
 * [RunningSidePanel] was told twelve things - these five, five acts, its modifier and its view
 * model - and its readings travel as this setup while its acts travel as [RunningSidePanelAsks]
 * (ADR-0239, ADR-0241). Two of the five members are exactly [RunningPanelViewModel]'s constructor,
 * which [runningPanelViewModel] hides so the call site names each port once.
 *
 * ```
 * RunningSidePanel(setup = RunningSidePanelSetup(openTabs = listOf(…), …), asks = …)
 * ```
 */
@Immutable
data class RunningSidePanelSetup(
  /** The server's kernel sessions, which the view model lists and ends. */
  val kernelSessions: KernelSessions,
  /** The server's terminals, which the view model lists and ends. */
  val terminalGateway: TerminalGateway,
  /** The main area's entries in opening order - `labShell.widgets('main')`. */
  val openTabs: List<RunningTab>,
  /** Whether any open tab's document owes a write - what enables Save All. */
  val saveAllEnabled: Boolean,
  /** What an extension's tab is drawn with, for its row's glyph - see [tabIcon]. */
  val documentContributions: List<DocumentContribution> = emptyList(),
) {
  /**
   * The panel's view model, built from the two ports that are its constructor.
   *
   * ```
   * val viewModel: RunningPanelViewModel = viewModel { setup.runningPanelViewModel() }
   * ```
   */
  internal fun runningPanelViewModel(): RunningPanelViewModel = RunningPanelViewModel(kernelSessions, terminalGateway)
}
