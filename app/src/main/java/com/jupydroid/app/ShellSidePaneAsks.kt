package com.jupydroid.app

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.port.KernelSessionModel
import com.jupydroid.app.domain.port.TerminalSession
import com.jupydroid.extension.api.SpaceHarnessInstallerOpener

/**
 * What the side pane asks of the shell: every act the pane and its bar can take, as one value. The
 * shell owns each act it passes, so a pane that is not wired leaves its act inert (ADR-0246).
 *
 * ```
 * ShellSidePaneAsks(onChoosePanel = { panel -> chrome.onChoosePanel(panel) }, onNewTerminal = { … })
 * ```
 */
@Immutable
data class ShellSidePaneAsks(
  /** The bottom bar or the rail chose another panel. */
  val onChoosePanel: (ShownPanel) -> Unit = {},
  /** A document was asked for by path - the explorer's row, a recent, or a contributed panel's link. */
  val openDocument: (String) -> Unit = {},
  /** `labShell.activateById` for a tapped tab row. */
  val onActivateTab: (NavKey) -> Unit = {},
  /**
   * The shared `application:close` - the shell's close gate, so a row's ✕ asks the same dirty question
   * the strip's would.
   */
  val onCloseTab: (NavKey) -> Unit = {},
  /** `docmanager:save-all` - see `saveAllOpenDocuments`. */
  val onSaveAllTabs: () -> Unit = {},
  /** `running:kernel-open-session` - opens (or reveals) the document a session row names. */
  val onOpenSession: (KernelSessionModel) -> Unit = {},
  /** `terminal:open` - reveals the terminal's tab or reattaches to the named shell. */
  val onOpenTerminal: (TerminalSession) -> Unit = {},
  /** Reports the browse request as handled, so it is not replayed. */
  val onBrowseRequestHandled: () -> Unit = {},
  /** Where a tapped search result puts the match, on its way to the editor that has to land on it. */
  val onRevealMatch: (MatchedLine) -> Unit = {},
  /**
   * Opens a shell - a row of the modal rail behind the bottom bar's More, already bound to the browsed
   * directory by `Navigation.kt`'s `rememberNewTerminal`. At two panes this act is unread: the bar is
   * not drawn and the launcher's Terminal card is the reach.
   */
  val onNewTerminal: () -> Unit = {},
  /**
   * Opens the app-wide Settings screen - see `NotebookBackStack.kt`'s `openSettings`. Read only at one
   * pane, from the foot of the modal rail behind More; beside two, `SidePanelRail` draws it (ADR-0109).
   */
  val onOpenSettings: () -> Unit = {},
  /**
   * Leaves the Space for the Spaces list - the dirty-gated leave. Read only at one pane, from the modal
   * rail's foot; beside two, `SidePanelRail` draws it.
   */
  val onLeaveWorkspace: () -> Unit = {},
  /**
   * Opens the Launcher - the bottom bar's third destination, which is a document rather than a
   * [SidePanel], so it is an act here and not a `chosen`.
   */
  val onOpenLauncher: () -> Unit = {},
  /** Reports the directory the explorer is showing, the launcher's cwd, hoisted to the navigation. */
  val onBrowsedDirectory: (String) -> Unit = {},
  /** Opens the entered Space's Settings at Harnesses, for a contributed panel's no-harness pointer. */
  val harnessInstaller: SpaceHarnessInstallerOpener = SpaceHarnessInstallerOpener {},
)
