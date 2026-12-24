package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What a marked run's bar asks of a notebook: its five acts, as one value.
 *
 * [SelectionTopBar] took eight parameters - the count, the head cell and whether a paste is
 * possible, then these five - and the three readings already fit beside one value, so only the acts
 * are grouped (ADR-0240; four readings and one value is five, which is the threshold). Values
 * only, and built by the caller from acts it already holds: `EditorTopBars` builds it once in a
 * `remember` keyed on the `viewModel`. `SelectionAsksTest` pins the equality that skip depends on.
 *
 * ```
 * SelectionTopBar(selectedCount = 3, headCell = cell, canPaste = false, asks = SelectionAsks(…))
 * ```
 */
@Immutable
data class SelectionAsks(
  val onDeselectAll: () -> Unit,
  val onSelectAll: () -> Unit,
  val onExtend: (SelectionReach) -> Unit,
  val onCellAction: (CellAction) -> Unit,
  /** `notebook:run-cell` over the whole run - see [RUN_MARKED_CELLS] for why it is on the bar. */
  val onRunMarked: () -> Unit = {},
)
