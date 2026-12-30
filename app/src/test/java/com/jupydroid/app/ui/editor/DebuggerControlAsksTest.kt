package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one debugger control bar asks of a notebook is one value.
 *
 * [DebuggerControlBar] took eight parameters - one reading, six acts and its modifier - and its
 * acts travel as [DebuggerControlAsks] while `stepping` stays a parameter because it is the one
 * reading the bar decides on (ADR-0245, ADR-0246).
 *
 * ```
 * DebuggerControlBar(stepping = state.stepping, asks = DebuggerControlAsks(onContinue = { … }, …))
 * ```
 */
class DebuggerControlAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = announces()
    val second = announces()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every act the bar wires is part of the value, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(announces(), announces().copy(onContinue = {}))
    assertNotEquals(announces(), announces().copy(onNext = {}))
    assertNotEquals(announces(), announces().copy(onStepIn = {}))
    assertNotEquals(announces(), announces().copy(onStepOut = {}))
    assertNotEquals(announces(), announces().copy(onTerminate = {}))
    assertNotEquals(announces(), announces().copy(onToggleVariables = {}))
  }

  /** The toggle is absent on a two-pane window, so no toggle is another value than one. */
  @Test
  fun aBarWithNoVariablesToggleIsAnotherValue() {
    assertNotEquals(announces(), announces().copy(onToggleVariables = null))
  }

  /**
   * The failure mode ADR-0245 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val calls = mutableListOf<String>()
    fun fresh() = announces().copy(onContinue = { calls += "continue" })

    assertNotEquals(fresh(), fresh())
  }

  /** The six acts one debugger bar is wired with, rebuilt from the same stable references. */
  private fun announces() = DebuggerControlAsks(
    onContinue = onContinue,
    onNext = onNext,
    onStepIn = onStepIn,
    onStepOut = onStepOut,
    onTerminate = onTerminate,
    onToggleVariables = onToggleVariables,
  )

  private val onContinue: () -> Unit = {}
  private val onNext: () -> Unit = {}
  private val onStepIn: () -> Unit = {}
  private val onStepOut: () -> Unit = {}
  private val onTerminate: () -> Unit = {}
  private val onToggleVariables: () -> Unit = {}
}
