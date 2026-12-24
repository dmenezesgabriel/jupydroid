package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the selection bar is asked to do is one value when a caller asks the same thing twice.
 *
 * [SelectionTopBar] was told eight things - the count, the head cell and whether a paste is
 * possible, then the five acts - and its three readings already fit beside one value, so only the
 * acts are grouped (ADR-0240). `EditorTopBars` builds it once from the `viewModel` it holds, and
 * Compose compares it to decide the skip.
 *
 * ```
 * SelectionTopBar(selectedCount = 3, headCell = cell, canPaste = false, asks = SelectionAsks(…))
 * ```
 */
class SelectionAsksTest {
  @Test
  fun theSameSelectionActsTwiceAreOneValue() {
    val first = selectionAsks()
    val second = selectionAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A selection nobody may run is the common case: the run's act defaults to nothing. */
  @Test
  fun aRunActNoCallerGaveIsTheSameValueEveryTime() {
    assertEquals(
      SelectionAsks(
        onDeselectAll = deselectAll,
        onSelectAll = selectAll,
        onExtend = extend,
        onCellAction = cellAction,
      ),
      SelectionAsks(
        onDeselectAll = deselectAll,
        onSelectAll = selectAll,
        onExtend = extend,
        onCellAction = cellAction,
      ),
    )
  }

  /**
   * The failure mode, pinned: an act the caller builds while composing is a new lambda at every
   * recomposition, so the value compares unequal and the bar is reached with the notebook's state.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    var runs = 0
    fun asks() = SelectionAsks(
      onDeselectAll = deselectAll,
      onSelectAll = selectAll,
      onExtend = extend,
      onCellAction = cellAction,
      onRunMarked = { runs++ },
    )

    assertNotEquals(asks(), asks())
  }

  /** The five acts a marked run's bar takes, rebuilt from the same references at each call. */
  private fun selectionAsks() = SelectionAsks(
    onDeselectAll = deselectAll,
    onSelectAll = selectAll,
    onExtend = extend,
    onCellAction = cellAction,
    onRunMarked = runMarked,
  )

  private val deselectAll: () -> Unit = { }
  private val selectAll: () -> Unit = { }
  private val extend: (SelectionReach) -> Unit = { }
  private val cellAction: (CellAction) -> Unit = { }
  private val runMarked: () -> Unit = { }
}
