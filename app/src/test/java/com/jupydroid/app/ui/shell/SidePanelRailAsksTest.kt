package com.jupydroid.app.ui.shell

import com.jupydroid.app.ShownPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the two-pane activity rail asks of the shell is one value.
 *
 * [SidePanelRail] took seven parameters - three readings and four acts - and the acts travel as
 * [SidePanelRailAsks] while the readings travel as [SidePanelRailReading] (ADR-0239, ADR-0240).
 *
 * ```
 * SidePanelRail(reading = …, asks = SidePanelRailAsks(onChoose = { … }, …))
 * ```
 */
class SidePanelRailAsksTest {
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
    assertNotEquals(asks(), asks(onOpenLauncher = {}))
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

  /** The four acts one activity rail is wired with, rebuilt from the same stable references. */
  private fun asks(
    onChoose: (ShownPanel) -> Unit = this.onChoose,
    onOpenLauncher: () -> Unit = this.onOpenLauncher,
    onOpenSettings: () -> Unit = this.onOpenSettings,
    onLeaveWorkspace: () -> Unit = this.onLeaveWorkspace,
  ) = SidePanelRailAsks(
    onChoose = onChoose,
    onOpenLauncher = onOpenLauncher,
    onOpenSettings = onOpenSettings,
    onLeaveWorkspace = onLeaveWorkspace,
  )

  private val onChoose: (ShownPanel) -> Unit = {}
  private val onOpenLauncher: () -> Unit = {}
  private val onOpenSettings: () -> Unit = {}
  private val onLeaveWorkspace: () -> Unit = {}
}
