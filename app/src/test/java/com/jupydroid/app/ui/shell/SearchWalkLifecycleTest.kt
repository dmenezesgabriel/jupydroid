@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.shell

import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.domain.model.SearchQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A walk's life: a superseded one is cancelled rather than merged, its results
 * accumulate, and the cap it reported reaches the state.
 */
class SearchWalkLifecycleTest : WorkspaceSearchFixture() {
  /**
   * **A superseded walk is cancelled, not merged**, which is what a `Delayer` plus a cancellation
   * token buys the reference - and what a result list would otherwise get wrong in the worst way,
   * by showing one query's hits under another query's text.
   */
  @Test
  fun aSupersededWalkIsCancelledRatherThanMerged() = runTest {
    val slow = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("cat.py" to "cat", "dog.py" to "dog")), millis = 5_000)
    val model = searchingIn(searcher = slow)

    model.queryChanged(SearchQuery("cat"))
    advanceTimeBy(SEARCH_ON_TYPE_DEBOUNCE_MILLIS + 1_000)
    model.queryChanged(SearchQuery("dog"))
    advanceUntilIdle()

    // **Both halves, because the first alone is not the claim.** A walk left to run to completion
    // also ends with the newer query's results on screen, since each walk empties the tree as it
    // starts - measured, by mutating `collectLatest` to `collect` and watching this pass. What says
    // it was *dropped* is that it never reached the end of its own flow.
    assertEquals(listOf("dog"), slow.finished.map { it.text })
    assertEquals(listOf("dog.py"), model.uiState.value.results.map { it.path })
  }

  /** One item per file, in the order the walk found them - the port's own promise, kept. */
  @Test
  fun resultsAccumulateInTheOrderTheyWereFound() = runTest {
    val model = searchingIn("b.py" to "cat", "a.py" to "cat")

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()

    assertEquals(listOf("a.py", "b.py"), model.uiState.value.results.map { it.path })
  }

  /**
   * The cap the walk reported reaches the state, because the panel has to draw it
   * (`searchView.ts:1897-1899`). Nothing here counts to 20000 - only the walk can answer it.
   */
  @Test
  fun theCapTheWalkReportedReachesTheState() = runTest {
    val model = searchingIn(searcher = CappedWorkspaceWalk())

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()

    assertTrue(model.uiState.value.limitHit)
  }

  /** An ordinary search says nothing was left out, so the panel draws no warning. */
  @Test
  fun anOrdinarySearchLeavesTheCapUnclaimed() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()

    assertFalse(model.uiState.value.limitHit)
  }

  /** A walk in flight is something the panel shows, and a finished one is not. */
  @Test
  fun theWalkIsReportedWhileItRunsAndNotAfterIt() = runTest {
    val model = searchingIn(searcher = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("a.py" to "cat")), millis = 5_000))

    model.queryChanged(SearchQuery("cat"))
    advanceTimeBy(SEARCH_ON_TYPE_DEBOUNCE_MILLIS + 1_000)
    assertTrue(model.uiState.value.searching)

    advanceUntilIdle()
    assertFalse(model.uiState.value.searching)
  }

  /**
   * **A walk has to have *finished* before the panel says anything about what it found**, and this
   * is the flag that says so - `showEmptyStage()` at the start of a walk, the messages added in
   * `onSearchComplete` (`searchView.ts:1900-1905`). Without it a box holding "cat" and no results
   * yet would read "No results found" for the length of the debounce.
   */
  @Test
  fun nothingIsSettledUntilAWalkHasFinished() = runTest {
    val model = searchingIn(searcher = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("a.py" to "cat")), millis = 5_000))

    model.queryChanged(SearchQuery("cat"))
    assertFalse(model.uiState.value.completed)
    advanceTimeBy(SEARCH_ON_TYPE_DEBOUNCE_MILLIS + 1_000)
    assertFalse(model.uiState.value.completed)

    advanceUntilIdle()
    assertTrue(model.uiState.value.completed)
  }

  /**
   * **What was found last stays settled while the next query is being typed**, which is the whole
   * of `showEmptyStage()` being called when a walk *starts* rather than when the box changes: a
   * result list that emptied on every keystroke would flicker under a thumb.
   */
  @Test
  fun theLastAnswerStandsWhileTheNextQueryIsBeingTyped() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()
    model.queryChanged(SearchQuery("catn"))

    assertTrue(model.uiState.value.completed)
    assertEquals(listOf("notes.py"), model.uiState.value.results.map { it.path })
  }
}
