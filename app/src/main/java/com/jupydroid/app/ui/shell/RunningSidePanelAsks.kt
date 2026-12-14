package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.port.KernelSessionModel
import com.jupydroid.app.domain.port.TerminalSession

/**
 * What one running panel asks the shell to do: its five acts, as one value.
 *
 * [RunningSidePanel] took five acts beside its readings. They travel as this value, separate from
 * [RunningSidePanelSetup] because a new port does not arrive with a new act and because the shell
 * owns every act it passes (ADR-0239, ADR-0240).
 *
 * ```
 * RunningSidePanel(asks = RunningSidePanelAsks(onActivateTab = { … }, …), setup = …)
 * ```
 */
@Immutable
data class RunningSidePanelAsks(
  /** `OpenTab.open()` - `labShell.activateById`. */
  val onActivateTab: (NavKey) -> Unit,
  /** `OpenTab.shutdown()` - `widget.close()`, through the caller's dirty gate. */
  val onCloseTab: (NavKey) -> Unit,
  /** `workbench.action.files.saveAll` - the Open Tabs section's Save All. */
  val onSaveAllTabs: () -> Unit,
  /** `running:kernel-open-session` - opens or reveals the document a session row names. */
  val onOpenSession: (KernelSessionModel) -> Unit,
  /** `terminal:open` - reattaches to the shell the server still holds. */
  val onOpenTerminal: (TerminalSession) -> Unit,
)
