package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import com.jupydroid.app.ShownPanel
import com.jupydroid.app.railOrder
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.extension.api.SidePanelContribution
import com.jupydroid.extension.api.focusRing

/**
 * The activity bar: which side panel is showing, and the only control that changes it.
 *
 * **Beside the whole shell, not inside the side area**, which is where the reference puts it:
 * `hboxPanel` holds `leftHandler.sideBar` next to the split that contains *both* the panel and the
 * document area (`packages/application/src/shell.ts:468-477`). An earlier plan row said "at the left edge
 * of the list pane"; reading the shell corrected it, and the correction is what lets the area
 * collapse to the bar alone while the document keeps the width.
 *
 * One item per `SidePanel` and per contributed panel, in [railOrder], and `selected` says which panel
 * is up - to the eye and to a screen reader at once, which is what a `NavigationRailItem` already
 * carries.
 *
 * ```
 * SidePanelRail(selected = panel, onChoose = { panel = panel.chosen(it) })
 * ```
 *
 * @param selected the panel on screen, or null when the area is collapsed - see `chosen`.
 * @param onChoose reports the pick as it was made. Whether picking the showing panel *collapses*
 *   the area is the caller's rule, not this one's, so that the two can be tested apart.
 * @param onOpenLauncher the tab strip's `+` - `launcher-extension`'s `addButtonEnabled` button,
 *   labelled *New Launcher*. A rail item and not a panel pick because the Launcher is a document:
 *   it has no selected state to hold.
 * @param onOpenSettings opens the app-wide Settings screen, from the rail's foot - see the item's
 *   own comment for why there.
 * @param onLeaveWorkspace leaves the Space for the Spaces list, from the rail's foot above Settings -
 *   the dirty-gated leave, so an unsaved document is asked about first.
 * @param contributions the panels extensions add (ADR-0104), each drawn with its own label and icon.
 */
@Composable
fun SidePanelRail(
  selected: ShownPanel?,
  onChoose: (ShownPanel) -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenSettings: () -> Unit,
  onLeaveWorkspace: () -> Unit,
  contributions: List<SidePanelContribution>,
  modifier: Modifier = Modifier,
) {
  val contributed = contributions.associateBy { it.id }
  // **`activityBar.background`, stated.** Material's default here is `colorScheme.surface`, which
  // this app maps to `editor.background` - so the rail used to be the same field as the document
  // beside it, with only the divider between them (
  // measured at y=900). The reference draws the bar a step off the page.
  NavigationRail(modifier = modifier, containerColor = chromePalette.activityBarBackground) {
    // The items are an open list - every extension adds a panel - so the panel region scrolls
    // inside the rail's own height rather than the rail asking for more: a window shorter than
    // the items would otherwise lay the foot out below it, still in the semantics tree and
    // unreachable to a press. The foot's two stay direct children, pinned where they were.
    RailPanelItems(contributions, contributed, selected, onChoose, onOpenLauncher)
    // **VS Code's Manage**: the gear is the global activity, drawn after the view containers at the
    // activity bar's foot (`vscode@3f3380c6 src/vs/workbench/browser/parts/globalCompositeBar.ts`,
    // `GLOBAL_ACTIVITY_ID` in `src/vs/workbench/common/activity.ts`), so it is on screen whatever
    // panel is - which the Files bar's gear, its home before this, was not. Always unselected for
    // the `+`'s reason: Settings opens in the main area, and selection there is the strip's.
    // The named way back to the list, beside the gear: always unselected for the same reason - it
    // leaves the workspace rather than showing a panel.
    NavigationRailItem(
      selected = false,
      onClick = onLeaveWorkspace,
      icon = { Icon(Icons.Filled.Home, contentDescription = null) },
      label = null,
      modifier = Modifier.semantics { contentDescription = LEAVE_WORKSPACE }.focusRing(),
    )
    NavigationRailItem(
      selected = false,
      onClick = onOpenSettings,
      icon = { Icon(Icons.Filled.Settings, contentDescription = null) },
      label = null,
      modifier = Modifier
        .semantics {
          contentDescription = OPEN_SETTINGS
          testTagsAsResourceId = true
        }
        .testTag(SETTINGS_ENTRY_TAG)
        .focusRing(),
    )
  }
}

/**
 * Settings' name, on the rail's gear and on the modal rail's row alike - one string, so a screen
 * reader and a Maestro flow address Settings the same way at either width.
 */
const val OPEN_SETTINGS = "Settings"

/**
 * The resource-id the app's own Settings entry answers to at either width, as
 * `testTagsAsResourceId` publishes it to the platform. **A flow taps this, never the bare name.**
 *
 * The name alone is ambiguous on the tablet: `tapOn: "Settings"` has opened Android's own Settings
 * app twice - once from the launcher's icon while it held the foreground under a flow, once from
 * the taskbar's. A resource-id is namespaced per app, so no other window can answer to this one,
 * and the `.maestro/open-settings.yaml` sub-flow is its single reach point.
 */
const val SETTINGS_ENTRY_TAG = "app-settings"

/**
 * The panel region: every destination in `railOrder`, then the launcher's `+` - scrolled inside the
 * rail's own height rather than asking the rail for more.
 */
@Composable
private fun ColumnScope.RailPanelItems(
  contributions: List<SidePanelContribution>,
  contributed: Map<String, SidePanelContribution>,
  selected: ShownPanel?,
  onChoose: (ShownPanel) -> Unit,
  onOpenLauncher: () -> Unit,
) {
  Column(
    Modifier
      .weight(1f)
      .verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(RAIL_ITEM_GAP),
  ) {
    railOrder(contributions.map { it.id }).forEach { panel ->
      RailPanelItem(panel, contributed, selected, onChoose)
    }
    // `launcher:create` as the tab strip's `+` - JupyterLab's own reach point for a launcher,
    // after the panels the way the tab strip's add button sits after the last tab. Always
    // unselected: it opens a document, and the document owns its selection state.
    NavigationRailItem(
      selected = false,
      onClick = onOpenLauncher,
      icon = { Icon(Icons.Filled.Add, contentDescription = null) },
      label = null,
      modifier = Modifier.semantics { contentDescription = NEW_LAUNCHER }.focusRing(),
    )
  }
}

/**
 * One panel destination. **Icon-only, which is the reference's own activity bar**: a 32px-wide tab
 * strip carrying a 20px icon and no text (`--jp-private-sidebar-tab-width: 32px`,
 * `packages/application/style/sidepanel.css:10,41-44`). Measured before it was chosen: "Table of
 * contents" is wider than the rail and spilled across the panel beside it (the run before this).
 * Material allows a rail item with no label, and the name is still on the item for a screen reader
 * and a flow. The name on the item rather than on the icon inside it, so a screen reader and a
 * Maestro flow address one string (ADR-0143).
 */
@Composable
private fun RailPanelItem(
  panel: ShownPanel,
  contributed: Map<String, SidePanelContribution>,
  selected: ShownPanel?,
  onChoose: (ShownPanel) -> Unit,
) {
  val (label, icon) = panel.labelAndIcon(contributed)
  NavigationRailItem(
    selected = panel == selected,
    onClick = { onChoose(panel) },
    icon = { Icon(icon, contentDescription = null) },
    modifier = Modifier.semantics { contentDescription = label }.focusRing(),
  )
}

/** A panel's own label and icon: the shell's from its enum, a contribution's from its extension. */
private fun ShownPanel.labelAndIcon(contributed: Map<String, SidePanelContribution>): Pair<String, ImageVector> {
  val shell = this as? ShownPanel.Shell
  if (shell != null) {
    val panel = shell.panel
    return panel.label to panel.icon
  }
  val contribution = contributed.getValue((this as ShownPanel.Contributed).id)
  return contribution.label to contribution.icon
}

/**
 * The way back to the Spaces list's name, on the strip's control, the rail's item and the modal rail's row
 * alike - one string, so every surface of a Space is addressed the same way.
 */
const val LEAVE_WORKSPACE = "Spaces"

/**
 * The gap between the rail's items - the rail's own `NavigationRailVerticalPadding`, which
 * `NavigationRail` spaces its direct children by (`androidx@cdb1a6a2
 * compose/material3/material3/src/commonMain/kotlin/androidx/compose/material3/NavigationRail.kt`).
 * The panel region is a `Column` of its own now, so it restates the gap the rail gave its items.
 */
private val RAIL_ITEM_GAP = 4.dp
