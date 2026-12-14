package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel
import com.jupydroid.extension.api.SidePanelContribution

/**
 * What the two-pane activity rail draws: the three readings [SidePanelRail] is told, as one value.
 *
 * [SidePanelRail] took seven parameters - these three and its four acts - and the readings are one
 * value so two reads of the same rail compare equal and Compose skips it (ADR-0239). The acts
 * travel as [SidePanelRailAsks] because a new contributed panel arrives as a value while its act
 * does not.
 *
 * ```
 * SidePanelRail(reading = SidePanelRailReading(selected = panel, contributions = …), asks = …)
 * ```
 */
@Immutable
data class SidePanelRailReading(
  /** The panel on screen, or null when the side area is collapsed. */
  val selected: ShownPanel?,
  /** The panels extensions add (ADR-0104), in the order their extensions were loaded. */
  val contributions: List<SidePanelContribution>,
)
