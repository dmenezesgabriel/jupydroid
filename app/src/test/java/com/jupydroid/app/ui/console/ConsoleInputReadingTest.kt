package com.jupydroid.app.ui.console

import com.jupydroid.app.domain.model.IndentUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the Console's input row reads is one value, and an unset reading is what the row drew before
 * the readings were holders: no run in progress, brackets closing, four-space indent, symbol row shown.
 */
class ConsoleInputReadingTest {
  @Test
  fun anUnsetReadingDrawsTheRowAsItAlwaysDid() {
    val reading = ConsoleInputReading()

    assertFalse(reading.running)
    assertTrue(reading.autoClosingBrackets)
    assertEquals(IndentUnit.SPACES_4, reading.indentUnit)
    assertTrue(reading.symbolRowShown)
  }

  @Test
  fun theSameValuesTwiceAreOneValue() {
    val first = ConsoleInputReading(running = true, autoClosingBrackets = false, symbolRowShown = false)
    val second = ConsoleInputReading(running = true, autoClosingBrackets = false, symbolRowShown = false)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Every reading is a fact of its own: a run in progress is not the same row as an idle one. */
  @Test
  fun everyReadingIsInTheOneValue() {
    assertNotEquals(ConsoleInputReading(), ConsoleInputReading(running = true))
    assertNotEquals(ConsoleInputReading(), ConsoleInputReading(autoClosingBrackets = false))
    assertNotEquals(ConsoleInputReading(), ConsoleInputReading(indentUnit = IndentUnit.TAB))
    assertNotEquals(ConsoleInputReading(), ConsoleInputReading(symbolRowShown = false))
  }
}
