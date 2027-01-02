package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import com.jupydroid.app.ShownPanel

/**
 * What the modal More rail asks of the shell: its four acts, as one value.
 *
 * [MoreRail] took four acts beside its readings. They travel as this value, separate from
 * [MoreRailReading] because a row is a value while a pick is a call on the shell (ADR-0245,
 * ADR-0246). The bar's launcher act is not in it: the rail never opens the launcher, so a fifth
 * act would be a dependency this client has no use for.
 *
 * ```
 * MoreRail(state = …, reading = …, asks = MoreRailAsks(onChoose = { … }, …))
 * ```
 */
@Immutable
data class MoreRailAsks(
  /** Reports a panel row's pick, as the bar's own items report theirs. */
  val onChoose: (ShownPanel) -> Unit,
  /** `terminal:create-new`, which gave the bar's fifth slot up to More. */
  val onNewTerminal: () -> Unit,
  /** Opens the app-wide Settings screen. */
  val onOpenSettings: () -> Unit,
  /** Leaves the Space for the Spaces list - the dirty-gated leave. */
  val onLeaveWorkspace: () -> Unit,
)
