package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the find bar is asked to do is one value when a caller asks the same thing twice.
 *
 * [FindTopBar] was told fourteen things - the three it draws with and the eleven acts on a
 * notebook's search - and now takes one value built from the acts its caller already holds
 * (ADR-0240's rule; [SearchOptionAsks] is projected from it for the menu that reads five of them).
 * Compose decides whether to skip the bar by comparing that value, so it has to compare equal
 * across a recomposition or the bar is reached every time the notebook's state is.
 *
 * ```
 * val asks = SearchAsks(onClose = onClose, onNext = onNext, …)
 * assertEquals(asks, SearchAsks(onClose = onClose, onNext = onNext, …))
 * ```
 */
class SearchAsksTest {
  @Test
  fun theSameSearchActsTwiceAreOneValue() {
    val first = searchAsks()
    val second = searchAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The replace row is closed on most searches, so seven of the eleven are omitted; the defaults
   * have to be the same value on both sides or the bar recomposes against itself for no reason.
   */
  @Test
  fun theActsNoSearchEverAnswersAreOneValueEveryTime() {
    assertEquals(
      SearchAsks(onQueryChanged = queryChanged, onPrevious = previous, onNext = next, onClose = close),
      SearchAsks(onQueryChanged = queryChanged, onPrevious = previous, onNext = next, onClose = close),
    )
  }

  /**
   * The failure mode, pinned: an act that captures something the caller builds while composing is
   * a new lambda at every recomposition, so the value compares unequal and the bar is reached.
   * `EditorTopBars` therefore builds this once from the `viewModel` it holds, and the tests' own
   * helpers pass acts they were handed.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val asked = mutableListOf<SearchQuery>()
    fun asks() = SearchAsks(
      onQueryChanged = { asked += it },
      onPrevious = previous,
      onNext = next,
      onClose = close,
    )

    assertNotEquals(asks(), asks())
  }

  /** The eleven acts one caller holds, rebuilt from the same references at each call. */
  private fun searchAsks() = SearchAsks(
    onQueryChanged = queryChanged,
    onPrevious = previous,
    onNext = next,
    onClose = close,
    onToggleReplaceShown = replaceShownToggled,
    onReplaceTextChanged = replaceTextChanged,
    onTogglePreserveCase = preserveCaseToggled,
    onReplace = replace,
    onReplaceAll = replaceAll,
    onToggleSearchOutputs = searchOutputsToggled,
    onToggleSearchInSelection = searchInSelectionToggled,
  )

  private val queryChanged: (SearchQuery) -> Unit = { }
  private val previous: () -> Unit = { }
  private val next: () -> Unit = { }
  private val close: () -> Unit = { }
  private val replaceShownToggled: () -> Unit = { }
  private val replaceTextChanged: (String) -> Unit = { }
  private val preserveCaseToggled: () -> Unit = { }
  private val replace: () -> Unit = { }
  private val replaceAll: () -> Unit = { }
  private val searchOutputsToggled: () -> Unit = { }
  private val searchInSelectionToggled: () -> Unit = { }
}
