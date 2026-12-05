package com.jupydroid.app.ui.editor

/**
 * Where a query matches in a notebook, and how the find bar counts through them - as pure
 * functions over [EditorUiState].
 *
 * **The reference keeps one search provider per cell and aggregates**: `matchesCount` sums them
 * (`packages/notebook/src/searchprovider.ts:141-146`) and `currentMatchIndex` adds up the counts
 * of every cell before the current one (`:118-136`), which is arithmetic that exists only because
 * the hits are held apart. Held as one list in document order they are already aggregated, so the
 * sums have nothing left to do and the cursor is an index into a list.
 *
 * Named apart from [NotebookSearch] the way [CellEdits] is from [NotebookCellEdits]: this is what
 * a search *is*, and that is what the screen asks of it.
 */

/**
 * One match: the cell it is in, the span it covers, and which text of that cell it is in.
 *
 * [outputAt] is null for the cell's **source** and otherwise the index of the rendered output it
 * was found in - the reference's own split, where a code cell holds one `CellSearchProvider` for
 * its editor and a `GenericSearchProvider` per output widget
 * (`packages/cells/src/searchprovider.ts:63-100`). The two are not interchangeable: only a source
 * match can be replaced, and only a source match is drawn by a text field.
 */
data class SearchHit(val cellId: String, val range: IntRange, val outputAt: Int? = null)

/**
 * Every match in the notebook, in document order.
 *
 * **Every cell, hidden or collapsed.** `startQuery` maps `this.widget.content.widgets` and builds a
 * provider for each with no visibility filter of any kind (`searchprovider.ts:352-386`) - so a
 * match under a collapsed heading is counted here, and reaching it is what reveals it
 * (`activateNewMatch`, and `expandParent` on `activeCellChanged`). Filtering here instead would
 * make the counter lie about a notebook that is merely folded up.
 *
 * All three cell kinds are searched, because all three have an editor the reference's
 * `CellSearchProvider` wraps - a raw cell included (`packages/cells/src/searchprovider.ts:30-58`).
 *
 * ```
 * state.searchHits(regex)   // [SearchHit("c1", 0..2), SearchHit("c3", 7..9)]
 * ```
 */
fun EditorUiState.searchHits(
  regex: Regex,
  /** `output` - *"Search Cell Outputs"*, **false** by default there too (`:228-243`). */
  includeOutputs: Boolean = false,
  /** `selection` - *"Search in %1 Selected Cells"*, also false by default (`:244-256`). */
  onlySelected: Boolean = false,
): List<SearchHit> {
  // `setIsActive(!filters.selection || isSelectedOrActive(cell))` (`:369-374`): the filter narrows
  // which cells are *searched*, and every cell is still walked so the order cannot change.
  val marked = when (onlySelected) {
    true -> selectedCellIds.toSet()
    false -> null
  }
  return cells.flatMap { cell ->
    if (marked != null && cell.id !in marked) return@flatMap emptyList()
    val sources = regex.findAll(cell.source).map { SearchHit(cell.id, it.range) }.toList()
    if (!includeOutputs) return@flatMap sources
    sources + outputHitsOf(cell.id, regex)
  }
}

/**
 * The matches in one cell's **outputs**, after its source - which is the order the reference
 * aggregates them in too (`super.matchesCount + outputsProvider.reduce(…)`,
 * `packages/cells/src/searchprovider.ts:88-100`).
 *
 * **Only what [RenderedOutput.Text] draws**: stream, stderr, a traceback and `text/plain`. The
 * reference searches its *rendered DOM*, so a table's text is searchable there; here markup and
 * tables become `RichBlock`s rather than one string, and a match counted in one could not be shown.
 * ADR-0043: an uncounted match is better than a counted one nobody can see.
 *
 * Indexed against the **rendered** list rather than the raw outputs, because that is what
 * [CellOutputs] draws and so what a highlight has to line up with.
 */
private fun EditorUiState.outputHitsOf(cellId: String, regex: Regex): List<SearchHit> =
  renderedOutputsOf(cellId).flatMapIndexed { at, output -> hitsIn(at, output, cellId, regex) }

private fun hitsIn(at: Int, output: RenderedOutput, cellId: String, regex: Regex): List<SearchHit> {
  val text = output as? RenderedOutput.Text ?: return emptyList()
  val matches = regex.findAll(text.text)
  val hits = matches.map { SearchHit(cellId, it.range, outputAt = at) }
  return hits.toList()
}

/**
 * What [CellOutputs] will draw for this cell, in its order - one derivation, so a hit's index and
 * the composable's index cannot disagree.
 */
internal fun EditorUiState.renderedOutputsOf(cellId: String): List<RenderedOutput> =
  outputs[cellId].orEmpty().mapNotNull { it.render() }

/**
 * Where a freshly typed query lands: the first hit at or after the selected cell, wrapping.
 *
 * `startQuery` ends with `highlightNext(true, { from: 'selection-start', … })` after seeding
 * `_currentProviderIndex` from `activeCellIndex` (`searchprovider.ts:389-401`), so a search opened
 * halfway down a long notebook lands beside what is already on screen rather than jumping to the
 * top. `loop` is true there, which is the wrap.
 *
 * **Cell-granular, where `selection-start` is caret-granular.** The reference seeds from the
 * caret's offset inside the active cell; [EditorUiState] holds no caret - fields keep their own,
 * ADR-0068's split - so "the selected cell" is the finest place a state-level landing can name.
 * [firstHitAtOrAfter] is the offset-aware half, kept for what replace needs.
 */
fun List<SearchHit>.firstHitFrom(state: EditorUiState): Int? {
  if (isEmpty()) return null
  // Positions rather than repeated `indexOf`, so landing costs one walk of the notebook and not
  // one per hit - the same reason [EditorContent] computes its maps once for the whole list.
  val position = state.cells.withIndex().associate { (at, cell) -> cell.id to at }
  // A notebook with no selected cell starts at the top, which is where `activeCellIndex` clamps
  // to on load anyway (`packages/notebook/src/widget.ts:1965-1974`).
  val selectedAt = position[state.selectedCellId] ?: 0
  return indexOfFirst { (position[it.cellId] ?: 0) >= selectedAt }.takeIf { it >= 0 } ?: 0
}

/**
 * The first hit at or after a position in the document, wrapping - where a replacement leaves the
 * cursor.
 *
 * `replaceCurrentMatch` walks the regenerated match list for
 * `allMatches[matchIdx].position >= positionAfterReplacement` and falls through to the next cell
 * when it finds none (`packages/codemirror/src/searchprovider.ts:356-386`, and the notebook's
 * `highlightNext(loop, { from: 'previous-match' })` above it). Both halves are one predicate here,
 * because the hits are already one list in document order.
 *
 * **Offset-aware, and [firstHitFrom] is not.** Landing by cell alone would send a replacement in
 * the *second* of two matches in one cell back to the first, which is backwards.
 */
fun List<SearchHit>.firstHitAtOrAfter(state: EditorUiState, cellId: String, offset: Int): Int? {
  if (isEmpty()) return null
  val position = state.cells.withIndex().associate { (at, cell) -> cell.id to at }
  val from = position[cellId] ?: 0
  return indexOfFirst { hit ->
    val at = position[hit.cellId] ?: 0
    at > from || (at == from && hit.range.first >= offset)
  }.takeIf { it >= 0 } ?: 0
}

/**
 * `highlightNext()` - one forward, wrapping, which is `loop = true`'s
 * `(index + length) % length` in `_stepNext` (`searchprovider.ts:660-706`).
 *
 * From nowhere it takes the first, because `_currentProviderIndex` is seeded before the walk
 * begins (`:646-648`).
 */
fun nextHit(current: Int?, total: Int): Int? {
  if (total == 0) return null
  // From nowhere the step starts just before the first hit, so it lands on it.
  val standing = current ?: (total - 1)
  return (standing + 1) % total
}

/** `highlightPrevious()` - the same step the other way, and from nowhere it takes the last. */
fun previousHit(current: Int?, total: Int): Int? {
  if (total == 0) return null
  // From nowhere the step starts just after the last hit, so it lands on it.
  val standing = current ?: 0
  return (standing - 1 + total) % total
}

/**
 * What the find bar reads between its arrows.
 *
 * `searchview.tsx:345-351` exactly: `-/-` with nothing found, and otherwise the **one-based**
 * position over the total, with a `-` for a position that is not on any match yet.
 */
fun searchCounterText(current: Int?, total: Int): String {
  if (total == 0) return "-/-"
  return current?.let { "${it + 1}/$total" } ?: "-/$total"
}
