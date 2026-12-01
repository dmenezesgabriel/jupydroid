package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How many cells the selection bar will act on, in words.
 *
 * Both halves are the reference's: `trans._n('Move Cell Up', 'Move Cells Up', selectedCells.length)`
 * (`packages/notebook-extension/src/index.ts:4287-4292`) spells the singular's noun out and leaves
 * the plural's to the count, so the number is what the eye lands on once there is more than one.
 */
class SelectionCountLabelTest {
  @Test
  fun oneCellSpellsTheCellOut() {
    assertEquals("1 cell selected", selectionCountLabel(1))
  }

  @Test
  fun aRunLetsTheCountCarryTheNoun() {
    assertEquals("3 selected", selectionCountLabel(3))
  }
}
