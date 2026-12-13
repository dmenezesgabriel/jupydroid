@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.shell

import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.domain.model.SearchQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the panel says when there is nothing to show: an emptied box, a pattern that
 * does not parse, and the state each leaves behind.
 */
class SearchSettledStateTest : WorkspaceSearchFixture() {
  /**
   * `if (contentPattern.length === 0) { this.clearSearchResults(false); return; }`
   *
   * **The workspace is not walked for a blank box**, which is the half an emptied result list does
   * not prove: a walk for the empty query finds nothing either, so both arrangements leave the same
   * screen behind. Measured - stubbing the guard out left this green until the walk itself was
   * counted.
   */
  @Test
  fun emptyingTheBoxClearsWhatWasFoundWithoutWalkingForIt() = runTest {
    val walk = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))
    val model = searchingIn(searcher = walk)

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()
    model.queryChanged(SearchQuery(""))
    advanceUntilIdle()

    assertTrue(model.uiState.value.results.isEmpty())
    assertFalse(model.uiState.value.limitHit)
    assertEquals(listOf("cat"), walk.queries.map { it.text })
  }

  /**
   * **A half-typed pattern says so and leaves what was found alone**, which is the reference's own
   * `if (!this.searchWidget.searchInput?.inputBox.isInputValid()) { return; }`
   * (`searchView.ts:1612-1614`): the box carries the complaint and the tree is not emptied under a
   * user who is mid-keystroke.
   */
  @Test
  fun aPatternThatDoesNotParseSaysSoAndKeepsWhatWasFound() = runTest {
    val walk = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))
    val model = searchingIn(searcher = walk)

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()
    model.queryChanged(SearchQuery("cat[", useRegex = true))
    advanceUntilIdle()

    assertTrue(model.uiState.value.parseError!!.contains("cat["))
    assertEquals(listOf("notes.py"), model.uiState.value.results.map { it.path })
    assertEquals(listOf("cat"), walk.queries.map { it.text })
  }

  /** The complaint goes as soon as the pattern parses again - a stale error is a wrong one. */
  @Test
  fun aPatternThatParsesAgainTakesTheComplaintBack() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery("cat[", useRegex = true))
    model.queryChanged(SearchQuery("cat[.]", useRegex = true))

    assertNull(model.uiState.value.parseError)
  }

  /** An emptied box has nothing settled to say, so the panel goes back to its box and nothing else. */
  @Test
  fun anEmptiedBoxHasNothingSettledToSay() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()
    model.queryChanged(SearchQuery(""))
    advanceUntilIdle()

    assertFalse(model.uiState.value.completed)
  }

  /** Nothing is walked for a blank box, so nothing claims to be walking either. */
  @Test
  fun anEmptyBoxIsNotAWalkInFlight() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery(""))
    advanceUntilIdle()

    assertFalse(model.uiState.value.searching)
  }
}
