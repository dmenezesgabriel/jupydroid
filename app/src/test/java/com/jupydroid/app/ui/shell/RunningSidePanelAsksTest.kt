package com.jupydroid.app.ui.shell

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.port.KernelSessionModel
import com.jupydroid.app.domain.port.TerminalSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one running panel asks of the shell is one value.
 *
 * [RunningSidePanel] took five acts beside its dependency set. They travel as
 * [RunningSidePanelAsks], separate from [RunningSidePanelSetup] because a new port does not arrive
 * with a new act and because the shell owns every act it passes (ADR-0239, ADR-0240).
 *
 * ```
 * RunningSidePanel(asks = RunningSidePanelAsks(onActivateTab = { … }, …), setup = …)
 * ```
 */
class RunningSidePanelAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the shell wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks(onActivateTab = {}))
    assertNotEquals(asks(), asks(onCloseTab = {}))
    assertNotEquals(asks(), asks(onSaveAllTabs = {}))
    assertNotEquals(asks(), asks(onOpenSession = {}))
    assertNotEquals(asks(), asks(onOpenTerminal = {}))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val activated = mutableListOf<NavKey>()

    assertNotEquals(
      asks(onActivateTab = { activated += it }),
      asks(onActivateTab = { activated += it }),
    )
  }

  /** The five acts one running panel asks the shell, rebuilt from the same references. */
  private fun asks(
    onActivateTab: (NavKey) -> Unit = this.onActivateTab,
    onCloseTab: (NavKey) -> Unit = this.onCloseTab,
    onSaveAllTabs: () -> Unit = this.onSaveAllTabs,
    onOpenSession: (KernelSessionModel) -> Unit = this.onOpenSession,
    onOpenTerminal: (TerminalSession) -> Unit = this.onOpenTerminal,
  ) = RunningSidePanelAsks(
    onActivateTab = onActivateTab,
    onCloseTab = onCloseTab,
    onSaveAllTabs = onSaveAllTabs,
    onOpenSession = onOpenSession,
    onOpenTerminal = onOpenTerminal,
  )

  private val onActivateTab: (NavKey) -> Unit = {}
  private val onCloseTab: (NavKey) -> Unit = {}
  private val onSaveAllTabs: () -> Unit = {}
  private val onOpenSession: (KernelSessionModel) -> Unit = {}
  private val onOpenTerminal: (TerminalSession) -> Unit = {}
}
