package com.jupydroid.app.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What [TerminalCanvas] reads from its caller is one value: the external row at its top edge and the
 * selection drawn reversed. A caller that passes neither gets the live screen with nothing selected
 * (ADR-0245).
 *
 * ```
 * TerminalCanvas(emulator, TerminalCanvasReading(topRow = -20))
 * ```
 */
class TerminalCanvasReadingTest {
  @Test
  fun theDefaultReadingIsTheLiveScreenWithNothingSelected() {
    val reading = TerminalCanvasReading()

    assertEquals(0, reading.topRow)
    assertNull(reading.selection)
  }

  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = TerminalCanvasReading(topRow = -3)
    val second = TerminalCanvasReading(topRow = -3)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Scrolling and a selection both change what is drawn, so each is part of the value. */
  @Test
  fun topRowAndSelectionAreBothPartOfTheValue() {
    val selection = TerminalTextSelection(startColumn = 0, startRow = 0, endColumn = 4, endRow = 0)
    val base = TerminalCanvasReading(topRow = 0, selection = selection)

    assertNotEquals(base, TerminalCanvasReading(topRow = -1, selection = selection))
    assertNotEquals(base, TerminalCanvasReading(topRow = 0, selection = null))
  }
}
