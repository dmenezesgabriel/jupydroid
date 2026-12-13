@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.shell

import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.domain.model.SearchQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the search box asks of the workspace, and when: a keystroke reaches the box at once and the
 * walk it causes is held back, so a burst of typing is one walk and not one per character.
 *
 * `SearchView`'s half of `searchView.ts` with the tree left out; VS Code answers both halves of
 * this and JupyterLab registers no workspace search at all (ADR-0062). What narrows a walk is
 * `SearchScopeTest`'s, and a walk's own life `SearchWalkLifecycleTest`'s.
 */
class WorkspaceSearchViewModelTest : WorkspaceSearchFixture() {
  /** The box has to echo a keystroke at once; only the *walk* it causes is held back. */
  @Test
  fun theBoxShowsWhatWasTypedBeforeAnythingIsSearched() = runTest {
    val model = searchingIn("notes.py" to "cat")

    model.queryChanged(SearchQuery("cat"))

    assertEquals("cat", model.uiState.value.query.text)
    assertTrue(model.uiState.value.results.isEmpty())
  }

  /** `search.searchOnType` is on by default, so stopping typing is what runs the search. */
  @Test
  fun typingStopsAndTheWorkspaceIsSearched() = runTest {
    val model = searchingIn("notes.py" to "cat", "other.py" to "dog")

    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()

    assertEquals(listOf("notes.py"), model.uiState.value.results.map { it.path })
    assertEquals(listOf(1), model.uiState.value.results.single().matches.map { it.line })
  }

  /**
   * **A burst of typing is one walk**, which is the whole of `search.searchOnTypeDebouncePeriod`:
   * a workspace walk per character would read the tree once per keystroke.
   */
  @Test
  fun aBurstOfTypingIsOneWalkAndNotOnePerCharacter() = runTest {
    val walk = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))
    val model = searchingIn(searcher = walk)

    listOf("c", "ca", "cat").forEach { model.queryChanged(SearchQuery(it)) }
    advanceUntilIdle()

    assertEquals(listOf("cat"), walk.queries.map { it.text })
  }

  /** Nothing is searched until the period is up - measured *at* the boundary, not around it. */
  @Test
  fun nothingIsWalkedBeforeTheDebouncePeriodIsUp() = runTest {
    val walk = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))
    val model = searchingIn(searcher = walk)

    model.queryChanged(SearchQuery("cat"))
    advanceTimeBy(SEARCH_ON_TYPE_DEBOUNCE_MILLIS)
    assertTrue(walk.queries.isEmpty())

    advanceTimeBy(1)
    assertEquals(listOf("cat"), walk.queries.map { it.text })
  }

  /**
   * **An option is walked at once, where a keystroke waits** - and that split is the reference's
   * own: `onDidOptionChange` calls `triggerQueryChange()` bare (`searchView.ts:712-713`), whose
   * default is `delay: 0` (`:1590`), while typing is the one caller that passes
   * `delay: searchOnTypeDebouncePeriod` (`:584`). A toggle is a decision already made; there is no
   * next character coming to wait for.
   *
   * The counterpart is [nothingIsWalkedBeforeTheDebouncePeriodIsUp], which measures the other arm
   * at its own boundary.
   */
  @Test
  fun anOptionIsWalkedAtOnceWhereAKeystrokeWaits() = runTest {
    val walk = SlowWorkspaceWalk(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))
    val model = searchingIn(searcher = walk)
    model.queryChanged(SearchQuery("cat"))
    advanceUntilIdle()

    model.optionChanged(SearchQuery("cat", caseSensitive = true))
    runCurrent()

    // No virtual time was advanced between the toggle and this line, so a walk that is here at all
    // is one that did not wait - and the flag it carries is what says the option reached it.
    assertEquals(listOf(false, true), walk.queries.map { it.caseSensitive })
    assertTrue(model.uiState.value.query.caseSensitive)
  }
}
