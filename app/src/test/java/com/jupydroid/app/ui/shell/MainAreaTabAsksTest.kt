package com.jupydroid.app.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one main-area tab asks of the shell is one value.
 *
 * [MainAreaTab] took twenty parameters - nine readings, ten acts and its modifier - and the acts
 * travel as [MainAreaTabAsks] while the readings travel as [MainAreaTabReading] (ADR-0239,
 * ADR-0240). The move-to-side-panel act is nullable: only a contributed tab gives one.
 *
 * ```
 * MainAreaTab(reading = …, asks = MainAreaTabAsks(onActivate = { … }, …))
 * ```
 */
class MainAreaTabAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the tab wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks().copy(onActivate = {}))
    assertNotEquals(asks(), asks().copy(onClose = {}))
    assertNotEquals(asks(), asks().copy(onCloseOthers = {}))
    assertNotEquals(asks(), asks().copy(onCloseRight = {}))
    assertNotEquals(asks(), asks().copy(onRename = {}))
    assertNotEquals(asks(), asks().copy(onSaveAs = {}))
    assertNotEquals(asks(), asks().copy(onRevert = {}))
    assertNotEquals(asks(), asks().copy(onDuplicate = {}))
    assertNotEquals(asks(), asks().copy(onDelete = {}))
    assertNotEquals(asks(), asks().copy(onMoveToSidePanel = {}))
  }

  /** A tab with no side panel to move to is the same value every time. */
  @Test
  fun theMoveActNoContributorGivesIsTheSameValueEveryTime() {
    val first = asksWithoutMove()
    val second = asksWithoutMove()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val activated = mutableListOf<Unit>()
    fun fresh() = asks().copy(onActivate = { activated += Unit })

    assertNotEquals(fresh(), fresh())
  }

  private fun asks() = asksWithoutMove().copy(onMoveToSidePanel = onMoveToSidePanel)

  private fun asksWithoutMove() = MainAreaTabAsks(
    onActivate = onActivate,
    onClose = onClose,
    onCloseOthers = onCloseOthers,
    onCloseRight = onCloseRight,
    onRename = onRename,
    onSaveAs = onSaveAs,
    onRevert = onRevert,
    onDuplicate = onDuplicate,
    onDelete = onDelete,
  )

  private val onActivate: () -> Unit = {}
  private val onClose: () -> Unit = {}
  private val onCloseOthers: () -> Unit = {}
  private val onCloseRight: () -> Unit = {}
  private val onRename: () -> Unit = {}
  private val onSaveAs: () -> Unit = {}
  private val onRevert: () -> Unit = {}
  private val onDuplicate: () -> Unit = {}
  private val onDelete: () -> Unit = {}
  private val onMoveToSidePanel: () -> Unit = {}
}
