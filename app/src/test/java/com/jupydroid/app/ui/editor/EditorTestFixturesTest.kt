package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/** [withCellChanged] names one cell and leaves every other cell exactly as it was. */
class EditorTestFixturesTest {
  private val cells = listOf(codeCell, markdownCell, secondCodeCell)

  @Test
  fun onlyTheNamedCellTakesTheChange() {
    val changed = cells.withCellChanged("c2") { it.copy(sourceHidden = true) }

    assertEquals(listOf("c1", "c2", "c3"), changed.map { it.id })
    assertEquals(listOf(false, true, false), changed.map { it.sourceHidden })
    assertEquals(listOf("print(1)", "# heading", "print(2)"), changed.map { it.source })
  }

  @Test
  fun aNameNoCellHasLeavesEveryCellAsItWas() {
    val unchanged = cells.withCellChanged("c9") { it.copy(sourceHidden = true) }

    assertEquals(cells, unchanged)
  }
}
