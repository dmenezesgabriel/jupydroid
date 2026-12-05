package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.extension.api.FocusRingDropdownMenuItem

/**
 * The actions the `⋮` on a cell header opens, on whichever surface the window has room for.
 *
 * One list of items, two presentations: a `ModalBottomSheet` where a dropdown would be a stretch
 * for a thumb, a `DropdownMenu` where it is the right weight. See [CellActionPresentation] for
 * the rule and why it is a width rule rather than a device one.
 *
 * The item labels are identical either way, so every test and every Maestro flow addresses the
 * same thing on both - which is the point of branching only the presentation.
 *
 * ```
 * CellActions(expanded = open, cell = cell, canPaste = false, onDismiss = { open = false }) { … }
 * ```
 */
@Composable
fun CellActions(
  expanded: Boolean,
  cell: Cell,
  canPaste: Boolean,
  onDismiss: () -> Unit,
  onAction: (CellAction) -> Unit,
  /** Whether a session can answer the inspect rows - see [cellActionItems]'s own rule. */
  inspection: Boolean = false,
  presentation: CellActionPresentation = currentCellActionPresentation(),
) {
  var pickingLevel by remember { mutableStateOf(false) }
  CellActionSurface(
    expanded = expanded && !pickingLevel,
    items = cellActionRows(
      items = cellActionItems(cell, canPaste, selecting = false, inspection = inspection),
      openHeadingPicker = { pickingLevel = true },
      onAction = onAction,
    ),
    // **The picker taking over is not a dismissal**, and forgetting that cost a red flow:
    // [CellActionSurface] dismisses after *every* choice, so the row that opens the second step
    // opened it and closed it in the same frame - the whole menu simply went away.
    onDismiss = { if (!pickingLevel) onDismiss() },
    presentation = presentation,
  )
  HeadingLevelSurface(
    expanded = expanded && pickingLevel,
    // Leaving the picker leaves the menu: it is a detour from that list, not a state of the cell,
    // so the step resets and the surface behind it does not come back.
    onDismiss = {
      pickingLevel = false
      onDismiss()
    },
    onAction = onAction,
    presentation = presentation,
  )
}

/**
 * The second step [CellAction.ChooseHeadingLevel] opens: H1 to H6, on the same surface the list
 * came from.
 *
 * The reference offers the six as six palette entries and no row at all
 * (`packages/notebook-extension/src/index.ts:5334-5339`); six rows in a menu that is eighteen long
 * already - and that a shared subflow exists purely to scroll - is the shape this departs from. A
 * second `CellActionSurface` rather than a nested menu, so the sheet-versus-dropdown rule, the row
 * height and the `Cell menu …` naming are all the ones next door.
 *
 * Shared by the cell's own menu and [SelectionTopBar]'s overflow, which is why it is not private.
 */
@Composable
internal fun HeadingLevelSurface(
  expanded: Boolean,
  onDismiss: () -> Unit,
  onAction: (CellAction) -> Unit,
  presentation: CellActionPresentation = currentCellActionPresentation(),
) = CellActionSurface(
  expanded = expanded,
  items = headingLevelItems().map { (label, action) -> label to { onAction(action) } },
  onDismiss = onDismiss,
  presentation = presentation,
)

/**
 * The list as a surface takes it: one row per label, every row acting on the cell except the heading
 * row, which asks for the second step ([HeadingLevelSurface]).
 *
 * Shared by [CellActions] and [SelectionTopBar]'s overflow, which both show [cellActionItems] and
 * each used to spell the rule out. It matters: [CellActionSurface] dismisses after *every* choice,
 * so a row that opened the picker and acted in the same frame closed it again before it appeared.
 */
internal fun cellActionRows(
  items: List<Pair<String, CellAction>>,
  openHeadingPicker: () -> Unit,
  onAction: (CellAction) -> Unit,
): List<Pair<String, () -> Unit>> =
  items.map { (label, action) -> label to cellActionRow(action, openHeadingPicker, onAction) }

/** [cellActionRows]'s per-row half: the one row that asks again is the heading one. */
private fun cellActionRow(
  action: CellAction,
  openHeadingPicker: () -> Unit,
  onAction: (CellAction) -> Unit,
): () -> Unit {
  if (action == CellAction.ChooseHeadingLevel) return openHeadingPicker
  return { onAction(action) }
}

/**
 * The surface itself, over any list of labelled things to do.
 *
 * Generic over the item rather than over [CellAction] because [SelectionTopBar]'s overflow mixes
 * two vocabularies - the four `extend-marked-cells-*` reaches and the cell actions under them -
 * and a second copy of the sheet-versus-dropdown rule is exactly the thing this file exists to
 * stop there being.
 */
@Composable
internal fun CellActionSurface(
  expanded: Boolean,
  items: List<Pair<String, () -> Unit>>,
  onDismiss: () -> Unit,
  presentation: CellActionPresentation = currentCellActionPresentation(),
) {
  if (!expanded) return
  val choose: (() -> Unit) -> Unit = { act ->
    act()
    onDismiss()
  }
  when (presentation) {
    CellActionPresentation.MENU -> CellActionMenu(items, onDismiss, choose)
    CellActionPresentation.SHEET -> CellActionSheet(items, onDismiss, choose)
  }
}

@Composable
private fun CellActionMenu(
  items: List<Pair<String, () -> Unit>>,
  onDismiss: () -> Unit,
  onChoose: (() -> Unit) -> Unit,
) {
  val rows = chosenRows(items, onChoose)
  DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
    rows.forEach { (label, onClick) -> CellActionRow(label = label, onClick = onClick) }
  }
}

/** The rows with each action already chosen through [onChoose], so the loops hold one call each. */
private fun chosenRows(
  items: List<Pair<String, () -> Unit>>,
  onChoose: (() -> Unit) -> Unit,
): List<Pair<String, () -> Unit>> = items.map { (label, act) -> label to { onChoose(act) } }

/**
 * One row on either surface, labelled for the accessibility tree as well as the eye - the height
 * and the naming the sheet and the menu share, so the two cannot drift.
 */
@Composable
private fun CellActionRow(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
  FocusRingDropdownMenuItem(
    modifier = modifier.semantics { contentDescription = cellMenuDescription(label) },
    text = { Text(label) },
    onClick = onClick,
  )
}

/**
 * The compact-width surface: full-width rows starting at the bottom of the screen, where a thumb
 * already is.
 *
 * `navigationBarsPadding` because the sheet draws to the bottom edge under edge-to-edge, and the
 * last row would otherwise sit under the gesture bar - the row most likely to be Delete.
 *
 * **Scrollable, and the test is what said so.** Thirteen rows do not fit a phone-height sheet,
 * and a plain `Column` inside one simply clips them - which is the same "the action is on screen
 * but out of reach" bug this surface exists to fix, reintroduced one layer down. A `Column` with
 * `verticalScroll` rather than a `LazyColumn`: the rows are few and short, and keeping every one
 * in the semantics tree is what lets a screen reader and a test walk the whole list.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CellActionSheet(
  items: List<Pair<String, () -> Unit>>,
  onDismiss: () -> Unit,
  onChoose: (() -> Unit) -> Unit,
) {
  // `skipPartiallyExpanded`: a sheet that opens half-height shows about five of thirteen rows
  // and asks the user to drag it before they can read the rest. A list of actions is not content
  // to peek at - it is the whole reason the sheet opened.
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
  ) {
    SheetStatusBarFollowsTheme()
    CellActionSheetRows(items = items, onChoose = onChoose)
  }
}

/**
 * The sheet's scrollable body.
 *
 * Scrollable, and the test is what said so: thirteen rows do not fit a phone-height sheet, and a
 * plain `Column` inside one simply clips them - which is the same "the action is on screen but out
 * of reach" bug this surface exists to fix, reintroduced one layer down. A `Column` with
 * `verticalScroll` rather than a `LazyColumn`: the rows are few and short, and keeping every one in
 * the semantics tree is what lets a screen reader and a test walk the whole list.
 */
@Composable
private fun CellActionSheetRows(items: List<Pair<String, () -> Unit>>, onChoose: (() -> Unit) -> Unit) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .navigationBarsPadding(),
  ) {
    val rows = chosenRows(items, onChoose)
    rows.forEach { (label, onClick) ->
      // A DropdownMenuItem outside a menu: it is the Material row for exactly this - a label that
      // runs an action - and using it keeps the two surfaces' rows the same height and the same
      // shape.
      CellActionRow(label = label, onClick = onClick, modifier = Modifier.fillMaxWidth())
    }
  }
}

/**
 * Named for the accessibility tree as well as the eye: "Delete" alone would also match any other
 * Delete on screen, and these are what a Maestro flow taps. Shared so the sheet and the menu are
 * addressed identically.
 */
private fun cellMenuDescription(label: String) = "Cell menu $label"
