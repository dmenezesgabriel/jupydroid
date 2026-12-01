package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CompiledQuery
import com.jupydroid.app.domain.model.SearchQuery
import com.jupydroid.app.domain.model.compile
import com.jupydroid.app.domain.model.replacementFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * What the find bar is asking of the notebook, and what it found - `SearchDocumentModel`
 * (`packages/documentsearch/src/searchmodel.ts`) with the parts a browser needed left out.
 *
 * Per sitting and not persisted, like [EditorUiState.markdownBeingEdited]: nbformat has nowhere to
 * say a document is being searched, and the reference disposes its model with the view.
 */
data class SearchState(
  val query: SearchQuery = SearchQuery(""),
  /** Every match, in document order - see [searchHits]. Empty while the box is. */
  val hits: List<SearchHit> = emptyList(),
  /** Which hit the bar is standing on, as an index into [hits]. */
  val current: Int? = null,
  /**
   * Whether the arrows put [current] where it is. A query also lands on a hit, beside the head, but
   * `startQuery` passes `scroll: false` and so reveals nothing (`searchprovider.ts:389-401`); only a
   * step owes the reader the match, which is what lets an output cut in the view stay cut while a
   * query is typed.
   */
  val currentStepped: Boolean = false,
  /** `_parsingError`: the pattern did not compile, and the box says so rather than throwing. */
  val parseError: String? = null,
  /** `documentsearch:startWithReplace` - whether the replace row is on the bar. */
  val replaceShown: Boolean = false,
  /** `SearchDocumentModel.replaceText` - what a replace writes. */
  val replaceText: String = "",
  /** `preserveCase` - see [replacementFor]. Off, as `_preserveCase = false` is. */
  val preserveCase: Boolean = false,
  /**
   * The `output` filter - *"Search Cell Outputs"*, **off** as the reference's default is
   * (`packages/notebook/src/searchprovider.ts:229-243`).
   */
  val searchOutputs: Boolean = false,
  /**
   * The `selection` filter - *"Search in %1 Selected Cells"*, also off by default (`:244-256`).
   *
   * **Cells only, never text inside one.** The reference's filter has a second mode:
   * `getSelectionState` answers `"single"` when one edit-mode cell has *lines* selected, and the
   * provider narrows to just those (`packages/notebook/src/searchprovider.ts:166-174`, `:264-276`).
   * Here a field's selection stays the field's own - [EditorUiState] carries no caret or marked
   * range inside a cell, which is ADR-0068's split - so the marked run is the only "selection" a
   * search can be scoped to.
   */
  val searchSelection: Boolean = false,
) {
  /**
   * Whether outputs are actually searched, which is not the same as the toggle being on.
   *
   * The reference declares the filter `supportReplace: false` and disables it while the replace
   * options are shown, saying so in the filter's own text: *"not available when replace options
   * are shown"* (`:233-236`). One rule here rather than a disabled control plus a guard in each
   * replace: with the row open there are no output hits, so a replace cannot stand on one.
   */
  val outputsSearched: Boolean get() = searchOutputs && !replaceShown
}

/**
 * `documentsearch:start`. Re-opening an open bar keeps what is in it, because the icon is a way in
 * and not a reset.
 *
 * The box opens **empty**: `getInitialQuery` is `window.getSelection()?.toString()`
 * (`packages/notebook/src/searchprovider.ts:287-291`), which on a touch device with nothing
 * selected is the empty string the reference also gets.
 */
fun EditorUiState.withSearchOpened(): EditorUiState {
  if (search != null) return this
  return copy(search = SearchState())
}

/** `documentsearch:end` - `endQuery()`, and the view goes with it. */
fun EditorUiState.withSearchClosed(): EditorUiState {
  if (search == null) return this
  return copy(search = null)
}

/**
 * A new query typed into the box: find everything, and land beside the selected cell.
 *
 * `_updateSearch` compiles the expression and either starts the query or ends it
 * (`searchmodel.ts:334-352`), and `startQuery` finishes by highlighting from `activeCellIndex`
 * with `scroll: false` - so typing finds and counts, and **does not move the notebook**. Only the
 * arrows do that, which is `activateNewMatch`'s first line (`searchprovider.ts:604-610`).
 *
 * No `searchDebounceTime` (`documentsearch-extension/schema/plugin.json`): the reference debounces
 * because each restart walks async providers over a live DOM. A re-find here is one synchronous
 * pass over state the next frame reads anyway, so the counter is honest on every keystroke rather
 * than 500 ms stale - a debounce would only delay it.
 */
fun EditorUiState.withSearchQuery(query: SearchQuery): EditorUiState {
  if (search == null) return this
  val compiled = query.compile()
  val hits = (compiled as? CompiledQuery.Matching)
    ?.let { searchHits(it.regex, search.outputsSearched, search.searchSelection) }
    .orEmpty()
  // `copy` of the search rather than a fresh one: `_updateSearch` rebuilds the *query*, and the
  // replacement text and its options are the view's, untouched by it (`searchmodel.ts:334-352`).
  return copy(
    search = when (compiled) {
      // A pattern that does not parse keeps the **last** query's hits: `_updateSearch`'s catch sets
      // `_parsingError` and returns before `endQuery` is reached, so the provider goes on
      // highlighting what the last good pattern found (`searchmodel.ts:339-369`). VS Code's
      // workspace panel reads the same way (`searchView.ts:1612-1614`).
      is CompiledQuery.Invalid -> search.copy(query = query, parseError = compiled.message)
      is CompiledQuery.Matching, CompiledQuery.Empty -> search.copy(
        query = query,
        hits = hits,
        current = hits.firstHitFrom(this),
        currentStepped = false,
        parseError = null,
      )
    },
  )
}

/**
 * Finds again over source that has changed under an open search.
 *
 * *"`startQuery` is also used as 'restartQuery' after each text change"* - the reference says so in
 * its own comment (`searchprovider.ts:391-395`), and without it the highlights would name
 * characters that have since moved. The same restart happens there on `cells.changed`
 * (`packages/notebook/src/searchprovider.ts:559-590`), which is why [NotebookCellEdits]' mutators
 * call this too: a deleted cell's hits would otherwise go on counting it.
 */
fun EditorUiState.withSearchRecomputed(): EditorUiState = search?.let { withSearchQuery(it.query) } ?: this

/**
 * Finds again where what changed is a cell's **outputs** rather than its source - a run's
 * stream arriving, or a re-run clearing the previous run's first.
 * `outputLengthChanged` rebuilds that cell's output providers and re-queries them
 * (`packages/cells/src/searchprovider.ts:76-81`, `:298-316`). Only while the search reads
 * outputs at all: a recompute that cannot change the hit list is a wasted walk per event.
 */
fun EditorUiState.withSearchedOutputsRecomputed(): EditorUiState {
  if (search?.outputsSearched != true) return this
  return withSearchRecomputed()
}

/**
 * `highlightNext` / `highlightPrevious` - one match on, wrapping, and the new one revealed.
 *
 * **This is where the reveal lives and typing a query is where it does not.** `startQuery` passes
 * `scroll: false` and `activateNewMatch` returns on that before doing anything
 * (`packages/notebook/src/searchprovider.ts:389-401`, `:604-610`); the arrows pass no options, so
 * `scroll` defaults to true and the whole of `activateNewMatch` runs.
 *
 * The head moves onto the match's cell, which is `activeCellIndex = _currentProviderIndex` there -
 * and is what fires `expandParent` in the reference, so it is the cause of the reveal rather than
 * a side effect of it. The anchor goes, because a marked run that survived a jump across the
 * notebook would be a run nobody chose.
 */
fun EditorUiState.withSearchStepped(reverse: Boolean): EditorUiState {
  val searching = search ?: return this
  return searching.steppingTo(this, reverse)
}

/** The step itself - one match on, or the same state when there is nothing to step to. */
private fun SearchState.steppingTo(state: EditorUiState, reverse: Boolean): EditorUiState {
  val moved = stepped(reverse)
  val landed = moved?.let { hits[it] } ?: return state.copy(search = copy(current = null))
  val revealed = state.withMatchRevealed(landed)
  return revealed.copy(
    search = copy(current = moved, currentStepped = true),
    selectedCellId = landed.cellId,
    anchorCellId = null,
  )
}

/** Which hit the step lands on, or null when there is nothing to step to. */
private fun SearchState.stepped(reverse: Boolean): Int? {
  if (reverse) return previousHit(current, hits.size)
  return nextHit(current, hits.size)
}

/** The `output` filter - see [SearchState.outputsSearched] for when it actually applies. */
fun EditorUiState.withSearchOutputs(on: Boolean): EditorUiState =
  search?.let { copy(search = it.copy(searchOutputs = on)).withSearchRecomputed() } ?: this

/**
 * The `selection` filter - the marked run rather than the whole notebook.
 *
 * `autoSearchInSelection` is not carried: the reference can arm the filter by itself when
 * `multiple-selected` or `any-selected` holds (`documentsearch-extension/src/index.ts`'s setting),
 * but on a bar that is opened and closed by hand the toggle that visibly moves is the row on it -
 * a filter that armed itself while the bar hid would be a narrowing nobody asked for.
 */
fun EditorUiState.withSearchInSelection(on: Boolean): EditorUiState =
  search?.let { copy(search = it.copy(searchSelection = on)).withSearchRecomputed() } ?: this

/** What the bar reads between its arrows - see [searchCounterText]. */
fun EditorUiState.searchCounter(): String =
  search?.let { searchCounterText(it.current, it.hits.size) } ?: searchCounterText(null, 0)

/**
 * The find bar, driven straight from the screen - the collaborator beside [NotebookCellSelection].
 *
 * Nothing here is written to disk, so it takes no [DocumentAutosave]: a search is a fact about
 * this sitting, and the reference's own model is disposed with the view.
 *
 * ```
 * val search = NotebookSearch(uiState)
 * search.start()
 * search.queryChanged(SearchQuery("cat"))
 * ```
 */
class NotebookSearch(
  private val uiState: MutableStateFlow<EditorUiState>,
  /**
   * Only ever asked to write by [step]: two of the three collapses a landing undoes are persisted
   * (`Cell.headingCollapsed`, `Cell.sourceHidden`), so reaching a hidden match changes the document
   * even though searching does not.
   */
  private val save: DocumentAutosave,
) {
  /** `documentsearch:start`. */
  fun start() = uiState.update { it.withSearchOpened() }

  /** The box was typed into. */
  fun queryChanged(query: SearchQuery) = uiState.update { it.withSearchQuery(query) }

  /** `documentsearch:highlightNext`. */
  fun next() = step(reverse = false)

  /** `documentsearch:highlightPrevious`. */
  fun previous() = step(reverse = true)

  /** The `output` filter - see [SearchState.outputsSearched]. */
  fun toggleOutputs() = uiState.update { it.withSearchOutputs(it.search?.searchOutputs != true) }

  /** The `selection` filter - the marked run rather than the whole notebook. */
  fun toggleInSelection() = uiState.update { it.withSearchInSelection(it.search?.searchSelection != true) }

  /** `documentsearch:end`. */
  fun end() = uiState.update { it.withSearchClosed() }

  /**
   * Steps, and writes only if the step actually changed the document.
   *
   * Two of the three collapses a landing can undo are persisted, so a step onto a hidden match has
   * to reach disk - and a step onto an ordinary one must not, or reading through a notebook's
   * matches would rewrite the file and reorder Recents for having been looked at. The cell list is
   * the whole of what persists here, so its identity is the exact question.
   */
  private fun step(reverse: Boolean) {
    val before = uiState.value
    val after = before.withSearchStepped(reverse)
    uiState.value = after
    if (after.cells !== before.cells) save.schedule()
  }
}
