package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.EditorSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one cell is told is one value when the same cell is read twice.
 *
 * [EditorCell] was told forty-two things - the two state holders it built (`CellHeaderState`,
 * `CellOutputsState`), the values the cell draws by and the fifteen acts - and the values are now
 * one reading (ADR-0245). Compose decides whether to skip the cell by comparing it, so two
 * readings built from one cell have to compare equal or every cell of the list is reached
 * whenever the one above it recomposes.
 *
 * ```
 * EditorCell(reading = EditorCellReading(header = CellHeaderState(cell = cell), cellInput = input), asks = …)
 * ```
 */
class EditorCellReadingTest {
  @Test
  fun theSameCellTwiceIsOneReading() {
    val first = cellReading()
    val second = cellReading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The header's own reading rides inside this one, so a different run is a different reading. */
  @Test
  fun anotherHeaderIsAnotherReading() {
    assertNotEquals(cellReading(), cellReading(header = CellHeaderState(cell = cell, executionCount = 2)))
  }

  /** The output area's reading rides inside this one too - a fold is a value the cell draws by. */
  @Test
  fun anotherOutputsStateIsAnotherReading() {
    assertNotEquals(cellReading(), cellReading(outputs = CellOutputsState(hidden = true)))
  }

  /** The active cell's stripe and its Run control both hang off the selection, so it is a value. */
  @Test
  fun aSelectedCellIsAnotherReading() {
    assertNotEquals(cellReading(), cellReading(selected = true))
  }

  /** What a tap into the cell changes: the mode decides the stripe and which field draws. */
  @Test
  fun aCellBeingTypedIntoIsAnotherReading() {
    assertNotEquals(cellReading(), cellReading(mode = CellMode.EDIT))
  }

  /** The settings are one of the three things a field draws with, so another set is another cell. */
  @Test
  fun anotherSettingIsAnotherReading() {
    assertNotEquals(cellReading(), cellReading(settings = EditorSettings(lineNumbersShown = false)))
  }

  /**
   * The focused input is carried as the screen's own instance - one `remember`ed value - and a
   * reading built around a fresh one never compares equal. Pinned because that is the failure a
   * caller constructing it per cell would cause, and it is why this reading's member has no
   * default (`EditorBottomReading.input`'s rule).
   */
  @Test
  fun aFreshInputIsNeverTheSameReading() {
    val first = EditorCellReading(header = CellHeaderState(cell = cell), cellInput = FocusedCellInput())
    val second = EditorCellReading(header = CellHeaderState(cell = cell), cellInput = FocusedCellInput())

    assertNotEquals(first, second)
  }

  /** The values one cell hands its own drawing, rebuilt from the same references at each call. */
  private fun cellReading(
    header: CellHeaderState = CellHeaderState(cell = cell),
    outputs: CellOutputsState = CellOutputsState(),
    selected: Boolean = false,
    mode: CellMode = CellMode.COMMAND,
    settings: EditorSettings = EditorSettings(),
  ) = EditorCellReading(
    header = header,
    outputs = outputs,
    selected = selected,
    mode = mode,
    settings = settings,
    cellInput = input,
  )

  private val cell = Cell(id = "cell-1", kind = CellKind.CODE, source = "print(1)")
  private val input = FocusedCellInput()
}
