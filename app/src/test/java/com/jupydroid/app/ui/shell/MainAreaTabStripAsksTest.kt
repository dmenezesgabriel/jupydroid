package com.jupydroid.app.ui.shell

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.ShownPanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one tab strip asks of the shell is one value.
 *
 * [MainAreaTabStrip] took sixteen parameters - seven readings and nine acts - and the acts travel
 * as [MainAreaTabStripAsks] while the readings travel as [MainAreaTabStripReading] (ADR-0239,
 * ADR-0240).
 *
 * ```
 * MainAreaTabStrip(reading = …, asks = MainAreaTabStripAsks(onCloseTab = { … }, …))
 * ```
 */
class MainAreaTabStripAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the strip wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks().copy(onCloseTab = {}))
    assertNotEquals(asks(), asks().copy(onLeaveWorkspace = {}))
    assertNotEquals(asks(), asks().copy(onShowSidePanel = {}))
    assertNotEquals(asks(), asks().copy(onRenameTab = {}))
    assertNotEquals(asks(), asks().copy(onSaveTabAs = {}))
    assertNotEquals(asks(), asks().copy(onRevertTab = {}))
    assertNotEquals(asks(), asks().copy(onDuplicateTab = {}))
    assertNotEquals(asks(), asks().copy(onDeleteTab = {}))
    assertNotEquals(asks(), asks().copy(onSaved = {}))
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

  private fun asks() = MainAreaTabStripAsks(
    onCloseTab = onCloseTab,
    onLeaveWorkspace = onLeaveWorkspace,
    onShowSidePanel = onShowSidePanel,
    onRenameTab = onRenameTab,
    onSaveTabAs = onSaveTabAs,
    onRevertTab = onRevertTab,
    onDuplicateTab = onDuplicateTab,
    onDeleteTab = onDeleteTab,
    onSaved = onSaved,
  )

  private val onCloseTab: (NavKey) -> Unit = {}
  private val onLeaveWorkspace: () -> Unit = {}
  private val onShowSidePanel: (ShownPanel) -> Unit = {}
  private val onRenameTab: (NavKey) -> Unit = {}
  private val onSaveTabAs: (NavKey) -> Unit = {}
  private val onRevertTab: (NavKey) -> Unit = {}
  private val onDuplicateTab: (NavKey) -> Unit = {}
  private val onDeleteTab: (NavKey) -> Unit = {}
  private val onSaved: (OpenDocument) -> Unit = {}
}
