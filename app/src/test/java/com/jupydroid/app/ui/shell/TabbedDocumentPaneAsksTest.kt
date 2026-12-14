package com.jupydroid.app.ui.shell

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.ShownPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one tabbed document pane asks of the shell is one value.
 *
 * [TabbedDocumentPane] took fifteen parameters - ten readings, four acts and its content slot -
 * and the acts travel as [TabbedDocumentPaneAsks] while the readings travel as
 * [TabbedDocumentPaneSetup] (ADR-0239, ADR-0241). The leave and side-panel acts default to
 * single no-op values because a pane without a workspace gate still draws.
 *
 * ```
 * TabbedDocumentPane(setup = …, asks = TabbedDocumentPaneAsks(onCloseTab = { … }, …), content = { … })
 * ```
 */
class TabbedDocumentPaneAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the pane wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks().copy(onCloseTab = {}))
    assertNotEquals(asks(), asks().copy(onLeaveWorkspace = {}))
    assertNotEquals(asks(), asks().copy(onOpenDocument = {}))
    assertNotEquals(asks(), asks().copy(onShowSidePanel = {}))
  }

  /** The two acts a caller may omit are the same values every time. */
  @Test
  fun theActsACallerMayOmitAreTheSameValueEveryTime() {
    val first = requiredAsks()
    val second = requiredAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val closed = mutableListOf<NavKey>()
    fun fresh() = asks().copy(onCloseTab = { closed += it })

    assertNotEquals(fresh(), fresh())
  }

  private fun asks() = requiredAsks().copy(
    onLeaveWorkspace = onLeaveWorkspace,
    onShowSidePanel = onShowSidePanel,
  )

  private fun requiredAsks() = TabbedDocumentPaneAsks(
    onCloseTab = onCloseTab,
    onOpenDocument = onOpenDocument,
  )

  private val onCloseTab: (NavKey) -> Unit = {}
  private val onLeaveWorkspace: () -> Unit = {}
  private val onOpenDocument: (String) -> Unit = {}
  private val onShowSidePanel: (ShownPanel) -> Unit = {}
}
