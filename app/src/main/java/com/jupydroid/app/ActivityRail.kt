package com.jupydroid.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.app.ui.shell.SidePanelRail
import com.jupydroid.app.ui.shell.SidePanelRailAsks
import com.jupydroid.app.ui.shell.SidePanelRailReading
import com.jupydroid.app.ui.shell.trailingBorder

/**
 * The activity bar beside the whole shell: the destinations that are not a document, and the
 * panels the side area can draw. Its own composable because the bar sits under the shell's first
 * content lambda, where its callbacks would otherwise nest a third level.
 */
@Composable
internal fun ActivityRail(shell: WorkspaceShell, chrome: WorkspaceChrome) {
  val container = shell.appContainer
  val settings = chrome.openSettings
  val launcher = chrome.openLauncher
  val leave = chrome.leaveWorkspace
  val sidePanel = chrome.sidePanel()
  val choose = chrome.onChoosePanel
  // The seam between the bar and whatever it is showing, **drawn by the bar** - which is where
  // both references put it, and the reason it is no longer a `VerticalDivider` beside it: the
  // width is budgeted into the bar itself,
  // `calc(var(--jp-private-sidebar-tab-width) + var(--jp-border-width))`
  // (`packages/application/style/sidepanel.css:41-44`), and VS Code's activity bar strokes its
  // own `border-right` (`parts/activitybar/media/activitybarpart.css:30-34`). Without it the
  // rail and the panel are one white field and the bar reads as part of the panel's content -
  // measured, and one of the three things the first run's screenshot showed and its assertions
  // could not.
  //
  // **And it is `activityBar.border` now, not whatever `outlineVariant` happened to be.** The
  // divider took `DividerDefaults.color`, which resolves to `panel.border` - the same hex as
  // this id in both default themes, a different id, and nothing holding it.
  SidePanelRail(
    reading = SidePanelRailReading(
      selected = sidePanel,
      contributions = container.sidePanelContributions,
    ),
    asks = SidePanelRailAsks(
      onChoose = { chosen -> choose(sidePanel.chosen(chosen)) },
      onOpenLauncher = launcher,
      onOpenSettings = settings,
      onLeaveWorkspace = leave,
    ),
    modifier = Modifier.trailingBorder(chromePalette.activityBarBorder),
  )
}
