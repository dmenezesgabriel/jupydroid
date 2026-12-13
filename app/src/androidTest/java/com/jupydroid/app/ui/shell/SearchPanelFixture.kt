package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTextInput
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.domain.model.MatchedFile
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.model.SearchProgress
import com.jupydroid.app.domain.model.SearchQuery
import com.jupydroid.app.domain.model.SearchScope
import com.jupydroid.app.domain.port.WorkspaceSearcher
import com.jupydroid.app.ui.scrollUntilFound
import com.jupydroid.app.ui.setThemedContent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule

/**
 * What every workspace-search suite needs: the panel opened over a workspace, the
 * presses it records, and the two walks its results are stated on.
 *
 * A base class rather than a function file because what is shared is stateful: the
 * composition rule, the recorded press, and the walk's own answers.
 */
open class SearchPanelFixture {
  @get:Rule val compose = createComposeRule()

  internal val opened = mutableListOf<Pair<String, Int>>()

  /**
   * The workspace a Replace All writes to, seeded **apart** from what the walk finds.
   *
   * Which is how it is on a device too: `FakeWorkspaceSearcher` answers a query out of a map of its
   * own, and the replace goes to the repository. Seeding both from one call site would hide the one
   * thing worth pinning - that a replace writes to what the *files* hold and not to what the panel
   * is drawing.
   */
  internal var workspace = FakeWorkspaceRepository()

  /** What a result row's press does: records the file and line the panel asked to open. */
  internal fun recordMatch(file: MatchedFile, match: MatchedLine) {
    opened += file.path to match.line
  }

  internal fun show(searcher: WorkspaceSearcher, files: Map<String, String> = emptyMap()) {
    workspace = FakeWorkspaceRepository(textByPath = files)
    val replace = WorkspaceReplace(OpenDocuments(), FakeNotebookRepository(), workspace)
    compose.setThemedContent {
      SearchSidePanel(
        searcher = searcher,
        replace = replace,
        onOpenMatch = ::recordMatch,
      )
    }
  }

  /**
   * Types into the box and waits for [until] to appear.
   *
   * The wait is real time rather than a virtual clock: the debounce runs on the main looper here,
   * so the 300 ms of `search.searchOnTypeDebouncePeriod` is 300 ms. What is waited *for* is named
   * by each test, because a helper that waited for "anything" would let a test pass on the wrong
   * thing appearing.
   */
  /**
   * Scrolls the panel until [what] is on screen, waiting for the walk that puts it there.
   *
   * **Scrolling is not the test being fussy - it is the claim.** With the glob boxes open, the
   * panel's fixed chrome is taller than this window, so a `LazyColumn` never composes the messages
   * or the tree until they are scrolled to: measured, by printing the semantics tree, which ended at
   * the exclude box. That is the state a reader would be stuck in if the panel were not one
   * scrolling surface (`SearchResults`' own doc carries the reading).
   *
   * The scroll is inside the wait because both have to succeed: the walk has 300 ms of debounce to
   * spend before the node exists at all, and until it exists there is nothing to scroll to.
   */
  internal fun scrollToSettled(what: SemanticsMatcher) =
    scrollUntilFound(compose, hasScrollAction(), what) { "the panel never scrolled to $what" }

  internal fun searchFor(text: String, until: SemanticsMatcher) {
    compose.onNodeWithContentDescription(SEARCH_WORKSPACE_BOX).performTextInput(text)
    compose.waitUntil(WALK_TIMEOUT_MILLIS) { compose.onAllNodes(until).fetchSemanticsNodes().isNotEmpty() }
  }
}

/** Long enough for the 300 ms debounce plus a walk of an in-memory workspace, short enough to fail. */
internal const val WALK_TIMEOUT_MILLIS = 5_000L

/** A walk that found something in a notebook's **second** cell - `INotebookCellMatchNoModel.index`. */
internal class NotebookWorkspaceWalk : WorkspaceSearcher {
  override fun search(query: SearchQuery, scope: SearchScope): Flow<SearchProgress> = flowOf(
    SearchProgress.Found(
      MatchedFile("analysis.ipynb", listOf(MatchedLine(line = 1, text = "print(cat)", range = 6..8, cell = 1))),
    ),
    SearchProgress.Complete(limitHit = false),
  )
}

/** A walk that stopped early - `search.maxResults`, without twenty thousand lines of it. */
internal class CappedWorkspaceWalk : WorkspaceSearcher {
  override fun search(query: SearchQuery, scope: SearchScope): Flow<SearchProgress> = flowOf(
    SearchProgress.Found(MatchedFile("many.py", listOf(MatchedLine(line = 1, text = "cat", range = 0..2)))),
    SearchProgress.Complete(limitHit = true),
  )
}
