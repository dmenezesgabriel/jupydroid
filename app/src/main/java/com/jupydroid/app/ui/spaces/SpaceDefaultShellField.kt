package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TerminalShell
import com.jupydroid.app.theme.Spacing
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.glyphBesideText

/**
 * The control's accessible name, carrying the current choice so a test and a Maestro flow read the
 * state off the one node they press - `cellTypeDescription`'s rule (`ui/editor/CellTypeControl.kt`).
 */
internal fun defaultShellDescription(displayName: String): String = "Terminal shell: $displayName"

/**
 * What the control shows for a stored pick the live probe no longer lists - `missingKernelLabel`'s
 * own mark - since `effectiveTerminalShell` starts `sh` in its place
 * (`app/src/main/java/com/jupydroid/app/domain/model/TerminalShell.kt`).
 */
internal fun missingShellLabel(name: String): String = "$name (missing)"

/** The drop-down arrow beside the shell's name at the default font scale: Material's own icon size. */
private val DEFAULT_SHELL_CARET = 24.dp

/** A choice's accessible name in the open menu. */
internal fun defaultShellPickDescription(displayName: String): String = "Make $displayName the terminal shell"

/** The catalog name of a stored id, or the id itself for one the catalog no longer knows. */
private fun catalogNameOf(id: String): String = TERMINAL_SHELL_CATALOG.firstOrNull { it.id == id }?.name ?: id

/**
 * What the shell control reads: [selected] by its catalog name while [choices] are unread, the
 * probe's name once they are, and [missingShellLabel] for one they do not list.
 *
 * ```
 * defaultShellFieldText(listOf(shell), selected = shell.id)   // shell.name
 * ```
 */
internal fun defaultShellFieldText(choices: List<TerminalShell>?, selected: String): String {
  if (choices == null) return catalogNameOf(selected)
  return choices.firstOrNull { it.id == selected }?.name ?: missingShellLabel(catalogNameOf(selected))
}

/**
 * The Space's terminal shell, picked among [choices] - the catalog shells the live probe found on
 * its disk, null while the probe runs. The control shows [selected] by its catalog name while
 * [choices] are read, and as [missingShellLabel] once they are read and do not list it. A pick
 * hands [onPick] the entry's id, which is what the settings store.
 *
 * The choices are probe-answered shells rather than the whole catalog for the same reason
 * `effectiveTerminalShell` exists: a pick the disk does not have reaches the server as
 * `shell_command`, and a new terminal would exec a binary that is not there.
 *
 * ```
 * SpaceDefaultShellField(shellChoices, selected = defaultShell, onPick = { defaultShell = it })
 * ```
 */
@Composable
internal fun SpaceDefaultShellField(choices: List<TerminalShell>?, selected: String, onPick: (String) -> Unit) {
  var open by remember { mutableStateOf(false) }
  val shown = defaultShellFieldText(choices, selected)
  fun openMenu() {
    open = true
  }
  fun closeMenu() {
    open = false
  }
  val pick: (String) -> Unit = { picked ->
    open = false
    onPick(picked)
  }
  Column(Modifier.padding(top = Spacing.sm)) {
    Text("Terminal shell", style = MaterialTheme.typography.labelLarge)
    Box {
      ShellFieldButton(shown, enabled = choices != null, onOpen = ::openMenu)
      ShellChoicesMenu(open, choices, onPick = pick, onDismiss = ::closeMenu)
    }
    Text("The shell a new terminal in this Space opens", style = MaterialTheme.typography.bodySmall)
  }
}

@Composable
private fun ShellFieldButton(shown: String, enabled: Boolean, onOpen: () -> Unit) {
  val described = Modifier.semantics {
    contentDescription = defaultShellDescription(shown)
    if (!enabled) disabled()
  }
  FocusRingTextButton(
    onClick = onOpen,
    enabled = enabled,
  ) {
    // The name goes inside the button's own merging subtree so the one accessible node it becomes
    // part of carries the Surface's `Disabled` and `OnClick` with it - on the button's own
    // `modifier` the name lands as a *sibling* node without `Disabled`, and the device reported the
    // field enabled while the probe still had it disabled (`SpaceSettingsDialogShellsTest`).
    // `disabled()` mirrors the same state on this node: the unmerged tree - the one uiautomator and
    // Maestro read - does not put the Surface's `Disabled` on the named leaf.
    Text(shown, modifier = described)
    val density = LocalDensity.current
    val caret = density.glyphBesideText(DEFAULT_SHELL_CARET, MaterialTheme.typography.labelLarge.fontSize)
    Icon(
      Icons.Filled.ArrowDropDown,
      contentDescription = null,
      modifier = Modifier.size(caret),
    )
  }
}

@Composable
private fun ShellChoicesMenu(
  open: Boolean,
  choices: List<TerminalShell>?,
  onPick: (String) -> Unit,
  onDismiss: () -> Unit,
) {
  DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
    val rows = choices.orEmpty()
    rows.forEach { shell -> ShellChoiceRow(shell, onPick) }
  }
}

@Composable
private fun ShellChoiceRow(shell: TerminalShell, onPick: (String) -> Unit) {
  FocusRingDropdownMenuItem(
    modifier = Modifier.semantics { contentDescription = defaultShellPickDescription(shell.name) },
    text = { Text(shell.name) },
    onClick = { onPick(shell.id) },
  )
}
