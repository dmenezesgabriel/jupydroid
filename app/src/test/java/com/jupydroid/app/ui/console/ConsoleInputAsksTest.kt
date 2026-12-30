package com.jupydroid.app.ui.console

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the Console's input row asks its caller is one value, and the acts it does not wire are one
 * value too.
 *
 * [ConsoleInputRow] took four acts beside its state and its reading. They travel as
 * [ConsoleInputAsks], because the caller already holds the view model they act on (ADR-0240).
 *
 * ```
 * ConsoleInputAsks(onSubmit = viewModel::submit)
 * ```
 */
class ConsoleInputAsksTest {
  private val onSubmit: () -> Unit = {}
  private val onSourceEdited: (String) -> Unit = {}
  private val onRecallPreviousEntry: () -> Unit = {}
  private val onRecallNextEntry: () -> Unit = {}

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = ConsoleInputAsks(onSubmit, onSourceEdited, onRecallPreviousEntry, onRecallNextEntry)
    val second = ConsoleInputAsks(onSubmit, onSourceEdited, onRecallPreviousEntry, onRecallNextEntry)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The three acts a caller may leave unwired default to one no-op value at every construction. */
  @Test
  fun theUnwiredActsAreTheSameValueEveryTime() {
    assertEquals(ConsoleInputAsks(onSubmit), ConsoleInputAsks(onSubmit))
  }

  /** Every act a caller wires is a fact of its own, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    val base = ConsoleInputAsks(onSubmit, onSourceEdited, onRecallPreviousEntry, onRecallNextEntry)

    assertNotEquals(base, ConsoleInputAsks({}, onSourceEdited, onRecallPreviousEntry, onRecallNextEntry))
    assertNotEquals(base, ConsoleInputAsks(onSubmit, { _: String -> }, onRecallPreviousEntry, onRecallNextEntry))
    assertNotEquals(base, ConsoleInputAsks(onSubmit, onSourceEdited, {}, onRecallNextEntry))
    assertNotEquals(base, ConsoleInputAsks(onSubmit, onSourceEdited, onRecallPreviousEntry, {}))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    assertNotEquals(ConsoleInputAsks(onSubmit = {}), ConsoleInputAsks(onSubmit = {}))
  }
}
