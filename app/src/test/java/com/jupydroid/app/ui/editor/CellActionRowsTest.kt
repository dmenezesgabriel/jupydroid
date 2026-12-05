package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one thing a cell-action surface needs beyond the labels: the row that opens the heading
 * picker takes a second step, and every other row acts on the cell.
 *
 * The cell menu ([CellActions]) and the selection bar's overflow ([SelectionTopBar]) both show
 * [cellActionItems], and forgetting this rule at either one costs a red flow: the surface dismisses
 * after *every* choice, so a row that opened the picker and acted in the same frame closed it again
 * before it appeared. One rule, so the two surfaces cannot drift.
 */
class CellActionRowsTest {
  @Test
  fun theHeadingRowAsksForTheNextStepInsteadOfActing() {
    val acted = mutableListOf<CellAction>()
    var pickerOpened = 0
    val row = cellActionRows(
      items = listOf(CHANGE_TO_HEADING to CellAction.ChooseHeadingLevel),
      openHeadingPicker = { pickerOpened++ },
      onAction = { acted += it },
    ).single()

    row.second()

    assertEquals(CHANGE_TO_HEADING, row.first)
    assertEquals("the picker opens once", 1, pickerOpened)
    assertTrue("and nothing is applied to the cell", acted.isEmpty())
  }

  @Test
  fun everyOtherRowActsOnTheCellAndOpensNothing() {
    val acted = mutableListOf<CellAction>()
    var pickerOpened = 0
    val rows = cellActionRows(
      items = listOf("Duplicate" to CellAction.Duplicate, "Delete" to CellAction.Delete),
      openHeadingPicker = { pickerOpened++ },
      onAction = { acted += it },
    )

    rows.forEach { it.second() }

    assertEquals(listOf(CellAction.Duplicate, CellAction.Delete), acted)
    assertEquals("no row but the heading one asks again", 0, pickerOpened)
  }

  /** The labels pass through untouched, in the order the list gave them. */
  @Test
  fun everyRowKeepsItsLabelAndItsPlace() {
    val rows = cellActionRows(
      items = listOf("Duplicate" to CellAction.Duplicate, CHANGE_TO_HEADING to CellAction.ChooseHeadingLevel),
      openHeadingPicker = {},
      onAction = {},
    )

    assertEquals(listOf("Duplicate", CHANGE_TO_HEADING), rows.map { it.first })
  }
}
