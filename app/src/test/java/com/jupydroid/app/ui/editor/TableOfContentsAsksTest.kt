package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one table-of-contents surface asks of its caller is one value.
 *
 * [TableOfContentsPanel] took two acts beside its readings. They travel as [TableOfContentsAsks],
 * separate from [TableOfContentsReading] because a heading is a value while an act is a call on
 * the caller (ADR-0239, ADR-0240).
 *
 * ```
 * TableOfContentsPanel(reading = …, asks = TableOfContentsAsks(onHeadingSelected = { … }, onDismiss = { … }))
 * ```
 */
class TableOfContentsAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the surface wires is part of the value. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks(onHeadingSelected = {}))
    assertNotEquals(asks(), asks(onDismiss = {}))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val chosen = mutableListOf<String>()
    fun fresh() = TableOfContentsAsks(
      onHeadingSelected = { chosen += it },
      onDismiss = onDismiss,
    )

    assertNotEquals(fresh(), fresh())
  }

  private fun asks(
    onHeadingSelected: (String) -> Unit = this.onHeadingSelected,
    onDismiss: () -> Unit = this.onDismiss,
  ) = TableOfContentsAsks(onHeadingSelected = onHeadingSelected, onDismiss = onDismiss)

  private val onHeadingSelected: (String) -> Unit = {}
  private val onDismiss: () -> Unit = {}
}
