package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel
import com.jupydroid.extension.api.SidePanelContribution

/**
 * What the one-pane activity bar draws: the two readings [SidePanelBar] is told, as one value.
 *
 * [SidePanelBar] took eight parameters - these two, its five acts and its modifier - and the
 * readings are one value so two reads of the same bar compare equal and Compose skips it
 * (ADR-0239). The acts travel as [SidePanelBarAsks].
 *
 * ```
 * SidePanelBar(reading = SidePanelBarReading(selected = panel, contributions = …), asks = …)
 * ```
 */
@Immutable
data class SidePanelBarReading(
  /**
   * The panel filling the pane. Never null, unlike the rail's: `ShownPanel.showingAtOnePane` is
   * what guarantees the caller has one to pass.
   */
  val selected: ShownPanel,
  /** The panels extensions add (ADR-0104), which [MoreRail] lists. */
  val contributions: List<SidePanelContribution>,
)
