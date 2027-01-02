package com.jupydroid.app.ui.terminal

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What [TerminalSelectionHandles] draws its two handles from is one value: the selection, the cell
 * and grid it is laid over, the row scrolled to, and where column 0 sits. The two acts it reports
 * through stay parameters, because no reading can hold a gesture's callbacks (ADR-0245).
 *
 * ```
 * TerminalSelectionHandles(SelectionHandlesReading(span, cell, grid, topRow, origin), onMoveEnd, onHeld)
 * ```
 */
class SelectionHandlesReadingTest {
  private val selection = TerminalTextSelection(startColumn = 1, startRow = 0, endColumn = 3, endRow = 2)
  private val cell = Size(10f, 20f)
  private val grid = IntSize(80, 24)
  private val origin = Offset(4f, 0f)

  @Test
  fun theSameFiveValuesTwiceAreOneValue() {
    val first = SelectionHandlesReading(selection, cell, grid, topRow = 0, origin = origin)
    val second = SelectionHandlesReading(selection, cell, grid, topRow = 0, origin = origin)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Each value moves a handle on screen, so a reading that dropped one would draw the wrong frame. */
  @Test
  fun everyValueIsInTheReading() {
    val base = SelectionHandlesReading(selection, cell, grid, topRow = 0, origin = origin)

    assertNotEquals(base, base.copy(selection = TerminalTextSelection(0, 0, 0, 0)))
    assertNotEquals(base, base.copy(cell = Size(11f, 20f)))
    assertNotEquals(base, base.copy(grid = IntSize(81, 24)))
    assertNotEquals(base, base.copy(topRow = -2))
    assertNotEquals(base, base.copy(origin = Offset(0f, 0f)))
  }
}
