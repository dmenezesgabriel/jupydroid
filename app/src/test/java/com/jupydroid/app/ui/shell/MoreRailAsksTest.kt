package com.jupydroid.app.ui.shell

import com.jupydroid.app.ShownPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the modal More rail asks of the shell is one value.
 *
 * [MoreRail] took seven parameters - three readings and four acts - and the acts travel as
 * [MoreRailAsks] while the readings travel as [MoreRailReading] (ADR-0239, ADR-0240). The bar's
 * launcher act is not in it: the rail never opens the launcher, so a fifth act would be a
 * dependency this client has no use for.
 *
 * ```
 * MoreRail(state = …, reading = …, asks = MoreRailAsks(onChoose = { … }, …))
 * ```
 */
class MoreRailAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the rail wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks(onChoose = {}))
    assertNotEquals(asks(), asks(onNewTerminal = {}))
    assertNotEquals(asks(), asks(onOpenSettings = {}))
    assertNotEquals(asks(), asks(onLeaveWorkspace = {}))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val chosen = mutableListOf<ShownPanel>()
    fun fresh() = asks(onChoose = { chosen += it })

    assertNotEquals(fresh(), fresh())
  }

  /** The four acts one modal rail is wired with, rebuilt from the same stable references. */
  private fun asks(
    onChoose: (ShownPanel) -> Unit = this.onChoose,
    onNewTerminal: () -> Unit = this.onNewTerminal,
    onOpenSettings: () -> Unit = this.onOpenSettings,
    onLeaveWorkspace: () -> Unit = this.onLeaveWorkspace,
  ) = MoreRailAsks(
    onChoose = onChoose,
    onNewTerminal = onNewTerminal,
    onOpenSettings = onOpenSettings,
    onLeaveWorkspace = onLeaveWorkspace,
  )

  private val onChoose: (ShownPanel) -> Unit = {}
  private val onNewTerminal: () -> Unit = {}
  private val onOpenSettings: () -> Unit = {}
  private val onLeaveWorkspace: () -> Unit = {}
}
