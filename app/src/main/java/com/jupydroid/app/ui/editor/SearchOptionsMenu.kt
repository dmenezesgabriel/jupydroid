package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.jupydroid.app.domain.model.SearchQuery
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.FocusRingIconButton

/**
 * The three things the reference puts on the box as toggle buttons - Match Case, Match Whole Word
 * and Use Regular Expression (`packages/documentsearch/src/searchview.tsx:185-210`).
 *
 * **In an overflow rather than on the bar**, which is the arithmetic [SelectionTopBar] already did
 * once and lost: the bar already carries a close, a box, a counter and two arrows, and three more
 * targets at 360dp leaves the box no room to show what was typed into it. They are also the half of
 * the search surface somebody changes once and then leaves alone, which is what an overflow is for.
 *
 * Flip labels rather than check marks, this app's convention throughout its menus - Android's
 * accessibility tree keeps a `DropdownMenuItem`'s toggled state on a node that carries no label,
 * so a check mark is a state no Maestro flow can read.
 */
@Composable
internal fun SearchOptionsMenu(
  search: SearchState,
  markedCells: Int,
  onQueryChanged: (SearchQuery) -> Unit,
  onToggleReplaceShown: () -> Unit,
  onTogglePreserveCase: () -> Unit,
  onToggleSearchOutputs: () -> Unit,
  onToggleSearchInSelection: () -> Unit,
) {
  val query = search.query
  var open by remember { mutableStateOf(false) }
  // The menu's rows, named at this function's own level: each row is a decision, and written inline
  // they sat under a `Box` and a `DropdownMenu` as well.
  val rows: @Composable ColumnScope.() -> Unit = {
    // Each row's action opens the menu closed and asks, so the list is one call apiece here.
    SearchOptionRow(on = query.caseSensitive, onLabel = IGNORE_CASE, offLabel = MATCH_CASE) {
      open = false
      onQueryChanged(query.copy(caseSensitive = !query.caseSensitive))
    }
    SearchOptionRow(on = query.wholeWords, onLabel = MATCH_ANYWHERE, offLabel = MATCH_WHOLE_WORD) {
      open = false
      onQueryChanged(query.copy(wholeWords = !query.wholeWords))
    }
    SearchOptionRow(on = query.useRegex, onLabel = SEARCH_PLAIN_TEXT, offLabel = USE_REGULAR_EXPRESSION) {
      open = false
      onQueryChanged(query.copy(useRegex = !query.useRegex))
    }
    // The `output` filter, and **not offered while the replace row is open** - the reference
    // declares it `supportReplace: false` and says so in the filter's own text, *"not available
    // when replace options are shown"* (`packages/notebook/src/searchprovider.ts:233-236`).
    ConditionalOptionRow(
      shown = !search.replaceShown,
      on = search.searchOutputs,
      onLabel = SEARCH_SOURCE_ONLY,
      offLabel = SEARCH_CELL_OUTPUTS,
      onPick = {
        open = false
        onToggleSearchOutputs()
      },
    )
    // The `selection` filter, offered only while there *is* a marked run - this app's rule for a
    // control whose two states would look identical, and the reference's own count in its label.
    ConditionalOptionRow(
      shown = markedCells > 0,
      on = search.searchSelection,
      onLabel = SEARCH_WHOLE_NOTEBOOK,
      offLabel = searchInSelection(markedCells),
      onPick = {
        open = false
        onToggleSearchInSelection()
      },
    )
    SearchOptionRow(on = search.replaceShown, onLabel = HIDE_REPLACE, offLabel = SHOW_REPLACE) {
      open = false
      onToggleReplaceShown()
    }
    // Only while there is a replacement for it to change, which is this app's rule for a control
    // whose two states look identical - and the reference's own placement, since it lives inside
    // the replace row there (`searchview.tsx:245-255`).
    ConditionalOptionRow(
      shown = search.replaceShown,
      on = search.preserveCase,
      onLabel = REPLACE_VERBATIM,
      offLabel = PRESERVE_CASE,
      onPick = {
        open = false
        onTogglePreserveCase()
      },
    )
  }
  // Boxed with its menu, which anchors to its parent layout node - the lesson [CellHeader],
  // [NotebookBar] and [EditorTopBar] each record.
  Box {
    FocusRingIconButton(onClick = { open = true }, modifier = named(SEARCH_OPTIONS)) {
      Icon(Icons.Filled.MoreVert, contentDescription = null)
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }, content = rows)
  }
}

/** One filter row, drawn only where the filter applies at all - a guard, so the menu keeps its order. */
@Composable
internal fun ConditionalOptionRow(shown: Boolean, on: Boolean, onLabel: String, offLabel: String, onPick: () -> Unit) {
  if (!shown) return
  SearchOptionRow(on = on, onLabel = onLabel, offLabel = offLabel, onPick = onPick)
}

/**
 * One flip row: the option's state and the two labels a tap can put on it. The label names what a
 * tap *will* make the option, never what it is - a check mark would be a state Android's
 * accessibility tree keeps on a node that carries no label (see [SearchOptionsMenu]).
 */
@Composable
internal fun SearchOptionRow(on: Boolean, onLabel: String, offLabel: String, onPick: () -> Unit) {
  val label = when (on) {
    true -> onLabel
    false -> offLabel
  }
  FocusRingDropdownMenuItem(text = { Text(label) }, onClick = onPick)
}
