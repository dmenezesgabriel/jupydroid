package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel
import com.jupydroid.extension.api.SidePanelContribution

/**
 * What the modal More rail draws: the two readings [MoreRail] is told, as one value.
 *
 * [MoreRail] took seven parameters - three readings, four acts and the rail's state - and these two
 * travel as one value so two reads of the same rail compare equal and Compose skips it (ADR-0245).
 * The [androidx.compose.material3.WideNavigationRailState] stays a parameter because it is a state
 * object the caller mutates in place, which a holder of values must not promise.
 *
 * ```
 * MoreRail(state = railState, reading = MoreRailReading(selected = panel, contributions = …), asks = …)
 * ```
 */
@Immutable
data class MoreRailReading(
  /** The panel filling the pane; a contributed panel's row is marked while it shows. */
  val selected: ShownPanel,
  /** The panels extensions add (ADR-0104), one row each in the order given. */
  val contributions: List<SidePanelContribution>,
)
