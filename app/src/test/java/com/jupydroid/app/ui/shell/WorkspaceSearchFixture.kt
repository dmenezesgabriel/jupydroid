@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.shell

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.domain.model.MatchedFile
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.model.SearchProgress
import com.jupydroid.app.domain.model.SearchQuery
import com.jupydroid.app.domain.model.SearchScope
import com.jupydroid.app.domain.port.WorkspaceSearcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule

/**
 * What every workspace-search suite needs: the main-dispatcher rule, and the model wired to a
 * workspace of files and the walk that answers it.
 *
 * A base class rather than a function file because what is shared is stateful: the rule, and
 * the model each behaviour is stated on.
 */
open class WorkspaceSearchFixture {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  internal fun searchingIn(vararg files: Pair<String, String>, searcher: WorkspaceSearcher? = null) =
    WorkspaceSearchViewModel(
      searcher ?: FakeWorkspaceSearcher(files.toMap()),
      WorkspaceReplace(OpenDocuments(), FakeNotebookRepository(), FakeWorkspaceRepository(textByPath = files.toMap())),
    )
}

/** A walk that takes time, and remembers what it was asked - the two halves a debounce is tested by. */
internal class SlowWorkspaceWalk(private val walk: WorkspaceSearcher, private val millis: Long = 0) :
  WorkspaceSearcher {
  /** What was asked for. Recorded *before* the delay, so it means "asked" and not "answered". */
  val queries = mutableListOf<SearchQuery>()

  /** Which files each walk was told to reach - the half `queries` cannot show. */
  val scopes = mutableListOf<SearchScope>()

  /** What ran to the end of its own flow. A cancelled walk never gets here, which is the point. */
  val finished = mutableListOf<SearchQuery>()

  override fun search(query: SearchQuery, scope: SearchScope): Flow<SearchProgress> = flow {
    queries += query
    scopes += scope
    delay(millis)
    emitAll(walk.search(query, scope))
    finished += query
  }
}

/** A walk that stopped early - `search.maxResults`, without twenty thousand lines of it. */
internal class CappedWorkspaceWalk : WorkspaceSearcher {
  override fun search(query: SearchQuery, scope: SearchScope): Flow<SearchProgress> = flowOf(
    SearchProgress.Found(MatchedFile("many.py", listOf(MatchedLine(line = 1, text = "cat", range = 0..2)))),
    SearchProgress.Complete(limitHit = true),
  )
}
