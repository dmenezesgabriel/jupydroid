package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel

/**
 * What the one-pane activity bar asks of the shell: its five acts, as one value.
 *
 * [SidePanelBar] took five acts beside its readings. They travel as this value, separate from
 * [SidePanelBarReading] because a panel is a value while a pick is a call on the shell
 * (ADR-0239, ADR-0240).
 *
 * ```
 * SidePanelBar(reading = …, asks = SidePanelBarAsks(onChoose = { … }, …))
 * ```
 */
@Immutable
data class SidePanelBarAsks(
  /** Reports the pick; re-picking the showing panel would collapse the only thing on screen. */
  val onChoose: (ShownPanel) -> Unit,
  /** The tab strip's `+` - `launcher-extension`'s *New Launcher*, which opens a document. */
  val onOpenLauncher: () -> Unit,
  /** Opens a shell - `terminal:create-new`, which [MoreRail] carries at one pane. */
  val onNewTerminal: () -> Unit,
  /** Opens the app-wide Settings screen, from [MoreRail]'s foot. */
  val onOpenSettings: () -> Unit,
  /** Leaves the Space for the Spaces list, from [MoreRail]'s foot above Settings. */
  val onLeaveWorkspace: () -> Unit,
)
