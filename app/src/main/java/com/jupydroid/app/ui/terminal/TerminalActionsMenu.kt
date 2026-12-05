package com.jupydroid.app.ui.terminal

import androidx.compose.foundation.layout.Box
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
import com.jupydroid.app.domain.model.TerminalFontSize
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.FocusRingIconButton

/**
 * The terminal's overflow: `terminal:increase-font`/`terminal:decrease-font`
 * (`packages/terminal-extension/src/index.ts:64-66`), filed under the reference's own Settings
 * menu (`:342-349`) and the command palette, and `terminal:paste`. This
 * app has no Settings screen, so - [com.jupydroid.app.ui.editor.NotebookActionsMenu]'s own
 * precedent for exactly this situation - they sit on the terminal's own bar.
 *
 * **A stepper, not a gesture.** Termux exposes the same setting through pinch-to-zoom
 * (`TermuxTerminalViewClient.onScale`), but no reference this app follows for its own *command
 * surface* names a gesture for this, and no `pointerInput` gesture exists anywhere in this
 * codebase yet - 3d is the step that establishes one, not this.
 *
 * Each row disables itself at its own bound rather than disappearing - the reference's own
 * `isEnabled` (`:771`, `:791`), read through a menu row instead of a command palette entry.
 */
@Composable
fun TerminalActionsMenu(
  fontSizeSp: Int,
  onIncreaseFontSize: () -> Unit,
  onDecreaseFontSize: () -> Unit,
  onPaste: () -> Unit,
) {
  var open by remember { mutableStateOf(false) }
  // One font-size step, either way: the rows name the direction, the caller the store.
  val onChangeFontSize: (Int) -> Unit = { step ->
    when (step > 0) {
      true -> onIncreaseFontSize()
      false -> onDecreaseFontSize()
    }
  }
  Box {
    FocusRingIconButton(onClick = { open = true }) {
      Icon(Icons.Filled.MoreVert, contentDescription = "Terminal actions")
    }
    TerminalMenuRows(
      open = open,
      onDismiss = { open = false },
      fontSizeSp = fontSizeSp,
      onChangeFontSize = onChangeFontSize,
      onPaste = onPaste,
    )
  }
}

/** The overflow's rows, each closing the menu before it asks - `onClick` then the command. */
@Composable
private fun TerminalMenuRows(
  open: Boolean,
  onDismiss: () -> Unit,
  fontSizeSp: Int,
  onChangeFontSize: (Int) -> Unit,
  onPaste: () -> Unit,
) {
  DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
    FocusRingDropdownMenuItem(
      text = { Text(INCREASE_TERMINAL_FONT_SIZE) },
      enabled = fontSizeSp < TerminalFontSize.MAX,
      onClick = {
        onDismiss()
        onChangeFontSize(TerminalFontSize.STEP)
      },
    )
    FocusRingDropdownMenuItem(
      text = { Text(DECREASE_TERMINAL_FONT_SIZE) },
      enabled = fontSizeSp > TerminalFontSize.MIN,
      onClick = {
        onDismiss()
        onChangeFontSize(-TerminalFontSize.STEP)
      },
    )
    // `terminal:paste` (`:717`) has no selection to need, so it is a row here as well as on the
    // floating toolbar - the one way to paste while nothing is selected.
    FocusRingDropdownMenuItem(
      text = { Text(PASTE_INTO_TERMINAL) },
      onClick = {
        onDismiss()
        onPaste()
      },
    )
  }
}

/** `terminal:increase-font`'s own label (`packages/terminal-extension/src/index.ts:767`). */
internal const val INCREASE_TERMINAL_FONT_SIZE = "Increase Terminal Font Size"

/** `terminal:decrease-font`'s own label (`:787`). */
internal const val DECREASE_TERMINAL_FONT_SIZE = "Decrease Terminal Font Size"

/** `terminal:paste`'s own label (`:738`). */
internal const val PASTE_INTO_TERMINAL = "Paste"
