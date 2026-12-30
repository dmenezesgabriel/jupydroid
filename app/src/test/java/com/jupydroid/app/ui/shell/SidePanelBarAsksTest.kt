package com.jupydroid.app.ui.shell

import com.jupydroid.app.ShownPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the one-pane activity bar asks of the shell is one value.
 *
 * [SidePanelBar] took eight parameters - two readings, five acts and its modifier - and the acts
 * travel as [SidePanelBarAsks] while the readings travel as [SidePanelBarReading] (ADR-0245,
 * ADR-0246).
 *
 * ```
 * SidePanelBar(reading = …, asks = SidePanelBarAsks(onChoose = { … }, …))
 * ```
 */
class SidePanelBarAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the bar wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks(onChoose = {}))
    assertNotEquals(asks(), asks(onOpenLauncher = {}))
    assertNotEquals(asks(), asks(onNewTerminal = {}))
    assertNotEquals(asks(), asks(onOpenSettings = {}))
    assertNotEquals(asks(), asks(onLeaveWorkspace = {}))
  }

  /**
   * The failure mode ADR-0245 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val chosen = mutableListOf<ShownPanel>()
    fun fresh() = asks(onChoose = { chosen += it })

    assertNotEquals(fresh(), fresh())
  }

  /** The five acts one activity bar is wired with, rebuilt from the same stable references. */
  private fun asks(
    onChoose: (ShownPanel) -> Unit = this.onChoose,
    onOpenLauncher: () -> Unit = this.onOpenLauncher,
    onNewTerminal: () -> Unit = this.onNewTerminal,
    onOpenSettings: () -> Unit = this.onOpenSettings,
    onLeaveWorkspace: () -> Unit = this.onLeaveWorkspace,
  ) = SidePanelBarAsks(
    onChoose = onChoose,
    onOpenLauncher = onOpenLauncher,
    onNewTerminal = onNewTerminal,
    onOpenSettings = onOpenSettings,
    onLeaveWorkspace = onLeaveWorkspace,
  )

  private val onChoose: (ShownPanel) -> Unit = {}
  private val onOpenLauncher: () -> Unit = {}
  private val onNewTerminal: () -> Unit = {}
  private val onOpenSettings: () -> Unit = {}
  private val onLeaveWorkspace: () -> Unit = {}
}
