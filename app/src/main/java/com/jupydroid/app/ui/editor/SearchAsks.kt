package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.SearchQuery

/**
 * What the find bar asks of a notebook: the eleven acts on a search, as one value.
 *
 * [FindTopBar] took fourteen parameters - the `SearchState` it reads, how many cells a marked run
 * holds, the counter's text, and these eleven acts - and the eleven were the majority. Values only,
 * on [CellHeaderState]'s rule (ADR-0239), and built by the caller from acts it already holds
 * (ADR-0240): `EditorTopBars` builds it once in a `remember` keyed on the `viewModel`, which is
 * what keeps the bar skipped when the notebook's state changes for another reason. A value rebuilt
 * around a lambda the caller creates while composing compares unequal every time, and
 * `SearchAsksTest` pins that failure mode.
 *
 * [SearchOptionAsks] is the five-act projection of this that the bar's overflow reads, so a menu
 * does not carry six acts it never calls.
 *
 * ```
 * FindTopBar(search = state.search!!, counter = state.searchCounter(), asks = SearchAsks(…))
 * ```
 */
@Immutable
data class SearchAsks(
  val onQueryChanged: (SearchQuery) -> Unit,
  /** `documentsearch:highlightPrevious`. */
  val onPrevious: () -> Unit,
  /** `documentsearch:highlightNext`. */
  val onNext: () -> Unit,
  val onClose: () -> Unit,
  /** `documentsearch:startWithReplace`, and its other half - see [SearchState.replaceShown]. */
  val onToggleReplaceShown: () -> Unit = {},
  val onReplaceTextChanged: (String) -> Unit = {},
  val onTogglePreserveCase: () -> Unit = {},
  /** `Replace` - the match the arrows are on. */
  val onReplace: () -> Unit = {},
  /** `Replace All` - every match in the notebook, as one undoable operation. */
  val onReplaceAll: () -> Unit = {},
  /** The `output` filter. */
  val onToggleSearchOutputs: () -> Unit = {},
  /** The `selection` filter. */
  val onToggleSearchInSelection: () -> Unit = {},
)
