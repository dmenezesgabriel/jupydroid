package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the find bar's overflow is asked to do is one value when its bar reads it twice.
 *
 * [SearchOptionsMenu] reads five of [SearchAsks]' eleven acts, so it is handed its own value rather
 * than the bar's: a menu that received all eleven would depend on six acts it never calls
 * (interface segregation), and one that received five parameters would still be over the count's
 * threshold. [FindTopBar] projects this from the acts it already holds, which keeps the skip: the
 * lambdas are the bar's own parameters, not ones this menu's caller builds.
 *
 * ```
 * SearchOptionsMenu(search = search, markedCells = 2, asks = SearchOptionAsks(…))
 * ```
 */
class SearchOptionAsksTest {
  @Test
  fun theSameOptionActsTwiceAreOneValue() {
    val first = optionAsks()
    val second = optionAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The failure mode, pinned: an act the menu's caller builds while composing is a new lambda at
   * every recomposition, so the value compares unequal and the menu is reached with its bar.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val asked = mutableListOf<SearchQuery>()
    fun asks() = SearchOptionAsks(
      onQueryChanged = { asked += it },
      onToggleReplaceShown = replaceShownToggled,
      onTogglePreserveCase = preserveCaseToggled,
      onToggleSearchOutputs = searchOutputsToggled,
      onToggleSearchInSelection = searchInSelectionToggled,
    )

    assertNotEquals(asks(), asks())
  }

  /** The five acts the overflow's rows take, rebuilt from the same references at each call. */
  private fun optionAsks() = SearchOptionAsks(
    onQueryChanged = queryChanged,
    onToggleReplaceShown = replaceShownToggled,
    onTogglePreserveCase = preserveCaseToggled,
    onToggleSearchOutputs = searchOutputsToggled,
    onToggleSearchInSelection = searchInSelectionToggled,
  )

  private val queryChanged: (SearchQuery) -> Unit = { }
  private val replaceShownToggled: () -> Unit = { }
  private val preserveCaseToggled: () -> Unit = { }
  private val searchOutputsToggled: () -> Unit = { }
  private val searchInSelectionToggled: () -> Unit = { }
}
