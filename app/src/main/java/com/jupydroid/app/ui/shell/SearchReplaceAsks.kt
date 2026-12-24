package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable

/**
 * What the shell's replace row asks of a search: its four acts, as one value.
 *
 * [SearchReplaceRow] took eight parameters - the four readings it draws with and these four acts -
 * and only the acts are grouped, because the four readings already fit beside one value (ADR-0240).
 * `SearchSidePanel`'s lazy item builds it once in a `remember` keyed on the `viewModel` it holds,
 * so Compose compares a value rather than four fresh lambdas every time the panel recomposes.
 *
 * ```
 * SearchReplaceRow(shown = true, replaceText = "", preserveCase = false, replaceAllEnabled = true,
 *   asks = SearchReplaceAsks(…))
 * ```
 */
@Immutable
data class SearchReplaceAsks(
  val onToggleShown: () -> Unit,
  val onReplaceTextChanged: (String) -> Unit,
  val onTogglePreserveCase: () -> Unit,
  val onReplaceAll: () -> Unit,
)
