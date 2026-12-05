package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarArrangement
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import com.jupydroid.app.ShownPanel
import com.jupydroid.app.SidePanel
import com.jupydroid.app.onePaneDestinations
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.extension.api.SidePanelContribution
import kotlinx.coroutines.launch

/**
 * The activity bar where the shell draws **one pane**: `SidePanelRail`'s bar, moved to the bottom.
 *
 * **A relocation, not an invention.** VS Code's own activity bar has a bottom position carrying the
 * same containers - `ActivityBarPosition.BOTTOM`
 * (`vscode/…/services/layout/browser/layoutService.ts:75-80`), driven by
 * `LayoutSettings.ACTIVITY_BAR_LOCATION` (`…/parts/activitybar/activitybarPart.ts:604-616`).
 * JupyterLab has the position (`'side' | 'top' | 'bottom'`,
 * `jupyterlab/packages/application/src/shell.ts:172`, a horizontal `lm-TabBar` that stretches its tabs,
 * `…/application/style/sidepanel.css:285-298`) but answers nothing about *when* to use it:
 * `packages/application/` has no media query and no width branch, and its `'desktop' | 'mobile'` form
 * factor (`packages/application/src/frontend.ts:28,44,120`) is never assigned.
 *
 * **Five items, and five is the ceiling**: the panels of [onePaneDestinations], the Launcher, and
 * More - Material's own band is *"three to five destinations of equal importance"*. More opens
 * [MoreRail], which holds what the bar does not: New terminal, every contributed panel, and
 * Settings at its foot (ADR-0109). Neither the Launcher nor More marks a panel, so nothing stays
 * selected for either - and while a contributed panel shows, no bar item is selected at all.
 *
 * ```
 * if (!twoPane) SidePanelBar(selected = showingPanel, onChoose = { sidePanel = it }, …)
 * ```
 *
 * @param selected the panel filling the pane. Never null, unlike the rail's: a collapsed area over
 *   an empty window is not a state - `ShownPanel.showingAtOnePane` is what guarantees the caller
 *   has one to pass. A contributed one is marked on its [MoreRail] row instead of on the bar.
 * @param onChoose reports the pick. **Not `SidePanel.chosen`'s toggle**: re-picking the showing
 *   panel here would collapse the only thing on screen, so the caller assigns rather than folds.
 * @param onOpenLauncher the tab-strip `+` - `launcher-extension`'s `addButtonEnabled` button,
 *   labelled *New Launcher* - drawn as a destination rather than a button because at one pane this
 *   bar is where top-level reach belongs.
 * @param onNewTerminal opens a shell - the reference's `terminal:create-new`, which it reaches
 *   from a launcher card. At one pane the launcher is behind the `+`, so [MoreRail] carries the
 *   second reach; at two the card is already on screen and the bar is not.
 * @param onOpenSettings opens the app-wide Settings screen, from [MoreRail]'s foot.
 * @param onLeaveWorkspace leaves the Space for the Spaces list, from [MoreRail]'s foot above Settings.
 * @param contributions the panels extensions add (ADR-0104), which [MoreRail] lists.
 */
@Composable
fun SidePanelBar(
  selected: ShownPanel,
  onChoose: (ShownPanel) -> Unit,
  onOpenLauncher: () -> Unit,
  onNewTerminal: () -> Unit,
  onOpenSettings: () -> Unit,
  onLeaveWorkspace: () -> Unit,
  contributions: List<SidePanelContribution>,
  modifier: Modifier = Modifier,
) {
  val moreRail = rememberWideNavigationRailState()
  val scope = rememberCoroutineScope()
  val openMore: () -> Unit = { scope.launch { moreRail.expand() } }
  // **The bar measures itself**, rather than being told a width or asking the window. At one pane
  // the pane *is* the window, so its own constraints are the width the rule is about - and a
  // constraint is what a test sets for this bar alone, where a `ForcedSize` would compact the
  // whole scene (`ActionRowPlacement` records what that cost).
  BoxWithConstraints(modifier = modifier) {
    OnePaneBarItems(
      selected = selected,
      onChoose = onChoose,
      onOpenLauncher = onOpenLauncher,
      onOpenMore = openMore,
      barWidth = maxWidth,
    )
  }
  MoreRail(
    moreRail,
    contributions,
    selected,
    onChoose,
    onNewTerminal = onNewTerminal,
    onOpenSettings = onOpenSettings,
    onLeaveWorkspace = onLeaveWorkspace,
  )
}

/**
 * The bar's own items: every [`onePaneDestinations`] panel, then the launcher's `+` and More.
 *
 * The same `activityBar.background` the rail states, because it is the same bar moved - the
 * reference gives its three `ActivityBarPosition`s one colour id, not three.
 */
@Composable
private fun OnePaneBarItems(
  selected: ShownPanel,
  onChoose: (ShownPanel) -> Unit,
  onOpenLauncher: () -> Unit,
  onOpenMore: () -> Unit,
  barWidth: Dp,
) {
  ShortNavigationBar(
    arrangement = itemArrangementAt(barWidth),
    containerColor = chromePalette.activityBarBackground,
  ) {
    onePaneDestinations.forEach { panel ->
      OnePaneBarItem(panel, selected, onChoose)
    }
    // `launcher:create` as the tab strip's `+` - JupyterLab's own reach point for a launcher,
    // after the panels the way the tab strip's add button sits after the last tab.
    ShortNavigationBarItem(
      selected = false,
      onClick = onOpenLauncher,
      icon = { Icon(Icons.Filled.Add, contentDescription = null) },
      label = null,
      modifier = Modifier.semantics { contentDescription = NEW_LAUNCHER },
    )
    // More takes the fifth slot New terminal gave up (ADR-0109): every destination past five
    // goes in the rail it opens, so the bar never grows a sixth item.
    ShortNavigationBarItem(
      selected = false,
      onClick = onOpenMore,
      icon = { Icon(Icons.Filled.Menu, contentDescription = null) },
      label = null,
      modifier = Modifier.semantics { contentDescription = MORE },
    )
  }
}

/**
 * One panel destination. **No label, which is the rail's rule and the reference's own.** VS Code's
 * activity bar is icon-only in all three of its positions, and this app already had the rule for the
 * rail: the name goes on the *item* so a screen reader and a Maestro flow address one string.
 * Measured before it was chosen: `ExplorerScreen` titles itself "Files" and `SearchSidePanel`
 * "Search", and a labelled item directly below either one would put that string on screen twice -
 * `onNodeWithText` throws on two matches and `tapOn` picks one of them. That is the reason for
 * departing from Material's "labels recommended".
 */
@Composable
private fun OnePaneBarItem(panel: SidePanel, selected: ShownPanel, onChoose: (ShownPanel) -> Unit) {
  ShortNavigationBarItem(
    selected = ShownPanel.Shell(panel) == selected,
    onClick = { onChoose(ShownPanel.Shell(panel)) },
    icon = { Icon(panel.icon, contentDescription = null) },
    label = null,
    modifier = Modifier.semantics { contentDescription = panel.label },
  )
}

/** The `+` item's name - `launcher-extension`'s own "New Launcher" tooltip. */
const val NEW_LAUNCHER = "New Launcher"

/**
 * The terminal row's name in [MoreRail] - the string the bar's item and the FilesBar's provisional
 * icon carried before it, kept so `tapOn: "New terminal"` still finds the one node answering for
 * `terminal:create-new` once the rail is open.
 */
const val NEW_TERMINAL = "New terminal"

/**
 * How the bar distributes its items at [barWidth] - and **the rule is the reference's own sentence**.
 *
 * `ShortNavigationBar`'s KDoc (material3 1.4.0): *"In small screens … its arrangement should be
 * [ShortNavigationBarArrangement.EqualWeight], so that the navigation items are equally distributed
 * on the bar"*; *"In medium screens … its arrangement should be
 * [ShortNavigationBarArrangement.Centered], so that the navigation items are distributed grouped on
 * the center of the bar"*.
 *
 * **The tablet is what asked for this, and only a screenshot could have.** P2y-c drew one bar at
 * both widths; measured at 800dp, each of two items was **396dp** wide with centres 404dp apart - a
 * 24dp icon inside a tap target half the window across, with the two controls stranded at the
 * quarter points. Grouped, `calculateCenteredContentHorizontalPadding` puts two items in 50% of the
 * bar, so their centres sit a quarter of it apart.
 *
 * A pure `Dp` predicate rather than a window query, so the seam a test drives is the same one the
 * bar reads.
 */
internal fun itemArrangementAt(barWidth: Dp): ShortNavigationBarArrangement =
  ShortNavigationBarArrangement.Centered.takeIf { barWidth >= WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND.dp }
    ?: ShortNavigationBarArrangement.EqualWeight
