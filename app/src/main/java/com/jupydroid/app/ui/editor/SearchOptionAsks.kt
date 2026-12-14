package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.SearchQuery

/**
 * What the find bar's overflow asks of a notebook: the five acts its rows take.
 *
 * [SearchOptionsMenu] reads five of [SearchAsks]' eleven, so it takes this projection rather than
 * the bar's whole value - a child handed eleven would depend on six acts it never calls, which is
 * the interface-segregation rule the working agreement states. [FindTopBar] projects it from the
 * acts it already holds, so the value is built out of the bar's own parameters and compares equal
 * across a recomposition (ADR-0240's condition).
 *
 * ```
 * SearchOptionsMenu(search = search, markedCells = marked, asks = SearchOptionAsks(…))
 * ```
 */
@Immutable
internal data class SearchOptionAsks(
  /** Each row rewrites the query it toggles rather than hiding its own toggle state. */
  val onQueryChanged: (SearchQuery) -> Unit,
  val onToggleReplaceShown: () -> Unit,
  val onTogglePreserveCase: () -> Unit,
  val onToggleSearchOutputs: () -> Unit,
  val onToggleSearchInSelection: () -> Unit,
)
