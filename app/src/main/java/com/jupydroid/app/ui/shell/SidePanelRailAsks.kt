package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel

/**
 * What the two-pane activity rail asks of the shell: its four acts, as one value.
 *
 * [SidePanelRail] took four acts beside its readings. They travel as this value, separate from
 * [SidePanelRailReading] because a panel is a value while a pick is a call on the shell
 * (ADR-0239, ADR-0240).
 *
 * ```
 * SidePanelRail(reading = …, asks = SidePanelRailAsks(onChoose = { … }, …))
 * ```
 */
@Immutable
data class SidePanelRailAsks(
  /** Reports the pick as it was made; whether re-picking collapses the area is the caller's rule. */
  val onChoose: (ShownPanel) -> Unit,
  /** The tab strip's `+` - `launcher-extension`'s *New Launcher*, which opens a document. */
  val onOpenLauncher: () -> Unit,
  /** Opens the app-wide Settings screen, from the rail's foot. */
  val onOpenSettings: () -> Unit,
  /** Leaves the Space for the Spaces list - the dirty-gated leave, from the rail's foot. */
  val onLeaveWorkspace: () -> Unit,
)
