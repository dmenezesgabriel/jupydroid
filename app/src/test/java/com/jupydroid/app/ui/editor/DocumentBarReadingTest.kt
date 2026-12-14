package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's document bar draws is one value when the same document is read twice.
 *
 * [EditorTopBar] was told twenty-two things - nine of them readings, twelve acts and the kernel
 * indicator's slot - and the nine readings are now one value ([DocumentBarActs] is the other half
 * of the pair). Values only, so two readings built from one document compare equal and a bar whose
 * notebook has not changed is skipped (ADR-0239).
 *
 * ```
 * EditorTopBar(reading = DocumentBarReading(canUndo = true, activeCellKind = CellKind.CODE), acts = …)
 * ```
 */
class DocumentBarReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = documentBarReading()
    val second = documentBarReading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The trail is rebuilt from the notebook's id at every recomposition - `ancestorCrumbsFor`
   * returns a new list of the same pairs - so a reading that compares unequal on that alone would
   * reach the bar every time the notebook's state changed.
   */
  @Test
  fun aTrailRebuiltFromTheSamePairsIsTheSameReading() {
    assertEquals(
      documentBarReading(crumbs = listOf("Workspace" to "", "reports" to "/reports")),
      documentBarReading(crumbs = listOf("Workspace" to "", "reports" to "/reports")),
    )
  }

  /** `canUndo` is the one reading a cell operation flips, and the bar draws one control by it. */
  @Test
  fun aBarThatCanUndoIsAnotherReading() {
    assertNotEquals(documentBarReading(), documentBarReading(canUndo = true))
  }

  /** The bar names the active cell's type, so a caret on another kind is another reading. */
  @Test
  fun aBarOnAnotherKindOfCellIsAnotherReading() {
    assertNotEquals(documentBarReading(), documentBarReading(activeCellKind = CellKind.MARKDOWN))
  }

  /** The nine readings one document hands its bar, rebuilt from the same values at each call. */
  private fun documentBarReading(
    canUndo: Boolean = false,
    activeCellKind: CellKind? = CellKind.CODE,
    crumbs: List<Pair<String, String>> = listOf("Workspace" to ""),
  ) = DocumentBarReading(
    canUndo = canUndo,
    canRedo = false,
    activeCellKind = activeCellKind,
    cellTypeOnBar = true,
    tableOfContentsHeadings = listOf(TocHeading(cellId = "cell-1", level = 1, text = "Intro")),
    tocNumbering = TocNumbering(numberHeaders = true),
    exportState = ExportState(),
    collapsibleRegion = 0.5f,
    crumbs = crumbs,
  )
}
