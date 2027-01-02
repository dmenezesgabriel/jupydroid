package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.BottomAppBar
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.jupydroid.extension.api.FocusRingIconButton

/**
 * `next`/`stepIn`/`stepOut`/`continue` plus `terminate`, shown only while
 * [EditorUiState.stoppedAt] is non-null - [NotebookBar]'s own sibling, for the one state a
 * notebook being read never reaches on its own.
 *
 * **Continue is [Icons.Filled.PlayArrow]**, an exact match rather than a substitute: the
 * reference's own `continueIcon` is `runIcon` (`packages/ui-components/style/icons/toolbar/run.svg`,
 * `M8 5v14l11-7z`), which is Material's Play triangle path verbatim. **The three step icons are
 * not** - `packages/ui-components/style/icons/debugger/{step-over,step-into,step-out}.svg` draw a
 * loop-arrow-over-a-dot and a mirrored pair of arrows-into/out-of-a-dot that
 * `material-icons-extended` (the curated classic set this app depends on, not the newer variable
 * Material Symbols font) does not carry - confirmed by inspecting the dependency jar. Named as a
 * departure rather than silently guessed: `SkipNext`/`ArrowDownward`/`ArrowUpward` are the closest
 * stock shapes standing in for step-over/step-into/step-out.
 *
 * **Terminate reuses [Icons.Filled.Stop]**, the same glyph [NotebookBar]'s own Interrupt already
 * draws - JupyterLab's own `terminate` command takes `stopIcon` too
 * (`debugger.ts:150`/`index.ts:1258`). **Never disabled by [stepping]**: it is the escape hatch
 * for a request stuck in flight - a tablet reproduction needed exactly this (a kernel
 * restart) to get free of a debug session Interrupt alone could not touch, so the one control
 * meant to work when everything else is stuck cannot be the one still waiting on it.
 *
 * **[DebuggerControlAsks.onToggleVariables] is null on a two-pane window**, the same rule
 * [EditorTopBar]'s own `onShowTableOfContents` already states:
 * [DebuggerSidePanel][com.jupydroid.app.ui.shell.DebuggerSidePanel] shows the call stack and
 * variables there instead, so a one-pane window is the only one with a surface to toggle at all.
 *
 * ```
 * DebuggerControlBar(stepping = state.stepping, asks = DebuggerControlAsks(onContinue = { … }, …))
 * ```
 */
@Composable
internal fun DebuggerControlBar(
  /** Whether one DAP round trip is in flight, which disables every command but Terminate. */
  stepping: Boolean,
  /** The six acts the bar offers - see [DebuggerControlAsks]. */
  asks: DebuggerControlAsks,
  modifier: Modifier = Modifier,
) {
  BottomAppBar(modifier = modifier.imePadding()) {
    // Disabled for the length of one DAP round trip - a second tap before the kernel reports
    // where it landed would send a stale command for a stop it has already left.
    DebugControl(
      glyph = Icons.Filled.PlayArrow,
      description = "Continue",
      onClick = asks.onContinue,
      enabled = !stepping,
    )
    DebugControl(glyph = Icons.Filled.SkipNext, description = "Step over", onClick = asks.onNext, enabled = !stepping)
    DebugControl(
      glyph = Icons.Filled.ArrowDownward,
      description = "Step into",
      onClick = asks.onStepIn,
      enabled = !stepping,
    )
    DebugControl(
      glyph = Icons.Filled.ArrowUpward,
      description = "Step out",
      onClick = asks.onStepOut,
      enabled = !stepping,
    )
    DebugControl(glyph = Icons.Filled.Stop, description = "Terminate", onClick = asks.onTerminate)
    val onToggleVariables = asks.onToggleVariables
    if (onToggleVariables != null) {
      DebugControl(
        glyph = Icons.AutoMirrored.Filled.List,
        description = SHOW_DEBUGGER_PANEL,
        onClick = onToggleVariables,
      )
    }
  }
}

/**
 * One control of the bar: a glyph a thumb aims at and the name a screen reader and a Maestro flow
 * read off the same node.
 *
 * A named unit rather than five copies of `FocusRingIconButton { Icon(…) }`, so the bar reads as
 * the six commands it offers and a seventh is one line.
 */
@Composable
private fun DebugControl(glyph: ImageVector, description: String, onClick: () -> Unit, enabled: Boolean = true) {
  FocusRingIconButton(onClick = onClick, enabled = enabled) {
    Icon(glyph, contentDescription = description)
  }
}
