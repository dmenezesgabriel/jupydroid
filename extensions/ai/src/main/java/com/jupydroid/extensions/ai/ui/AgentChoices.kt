package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import com.jupydroid.extension.api.FocusRingDropdownMenuItem

/**
 * One [control] named on a chip that opens the values it offers, the one in use checked. jupyter-ai labels
 * a control with its value's name (`currentControlLabel`).
 *
 * Its "Default (<current>)" row is not drawn: the persona applies a pick and keeps it with the chat
 * (jupyter_ai_acp_client 0.3.3 `base_acp_persona.py`, `_record_config_choice`, in the shipped rootfs),
 * so after one question "default" would name the pick.
 */
@Composable
internal fun AgentChoiceChip(control: ChatControl) {
  var listed by remember { mutableStateOf(false) }
  val tallest = tallestList()
  val chip = control.chip
  Box {
    ChipButton(control.valueName, Modifier.testTag(chip.tag)) { listed = true }
    ControlMenu(control, tallest, expanded = listed, onDismiss = { listed = false })
  }
}

/** [control]'s values in a menu, [expanded] while its chip is open; a pick closes it and takes the value. */
@Composable
private fun ControlMenu(control: ChatControl, tallest: Dp, expanded: Boolean, onDismiss: () -> Unit) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    ChoiceList(control, tallest) { option ->
      onDismiss()
      control.onPick(option)
    }
  }
}

/**
 * The values [control] offers, at most [tallest], the one in use first and checked: under a search field
 * when its chip is searchable, which stays put while the values scroll beneath it. jupyter-ai opens on its
 * search field focused (jupyter-ai-persona-manager@d5ed04b `src/persona-controls.tsx`, `ControlMenu`), as
 * VS Code's phone sheet does (vscode@3f3380c `src/vs/sessions/browser/parts/mobile/mobilePickerSheet.ts`).
 * Its query is gone once the list closes.
 */
@Composable
private fun ChoiceList(control: ChatControl, tallest: Dp, onPick: (String) -> Unit) {
  var query by remember { mutableStateOf("") }
  val chip = control.chip
  Column(Modifier.heightIn(max = tallest).testTag("${chip.tag}-list")) {
    ChoiceListBody(control, query, onQuery = { query = it }, onPick)
  }
}

/** The field a searchable list opens on, and the values beneath it, scrolling inside the list's height. */
@Composable
private fun ColumnScope.ChoiceListBody(
  control: ChatControl,
  query: String,
  onQuery: (String) -> Unit,
  onPick: (String) -> Unit,
) {
  val chip = control.chip
  if (chip.searchable) ChoiceSearch(query, "${chip.tag}-search", focused = true, onQuery)
  Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
    ChoiceRows(control, query, onPick)
  }
}

/** A row for each value [control] offers that [query] matches (`AgentChoice.listing`), the one in use checked. */
@Composable
internal fun ChoiceRows(control: ChatControl, query: String, onPick: (String) -> Unit) {
  val choice = control.choice
  val inUse = choice.inUse(control.picked)
  val listing = choice.listing(control.picked, query)
  if (listing.isEmpty()) FocusRingDropdownMenuItem(text = { Text("No matches") }, onClick = {}, enabled = false)
  listing.forEach { option ->
    FocusRingDropdownMenuItem(
      text = { Text(option.name) },
      leadingIcon = { InUseMark(option.id == inUse) },
      onClick = { onPick(option.id) },
    )
  }
}

/** Material's check marks the value in use; every other value is drawn without one. */
@Composable
private fun InUseMark(checked: Boolean) {
  if (checked) Icon(Icons.Filled.Check, contentDescription = "In use")
}

/**
 * The field a searchable list opens on, [focused] so the keyboard is up to type the first letter where the
 * list is the model's alone.
 */
@Composable
internal fun ChoiceSearch(query: String, tag: String, focused: Boolean, onQuery: (String) -> Unit) {
  val focus = remember { FocusRequester() }
  TextField(
    value = query,
    onValueChange = onQuery,
    singleLine = true,
    placeholder = { Text("Search models") },
    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
    modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(tag),
  )
  if (focused) LaunchedEffect(focus) { focus.requestFocus() }
}
