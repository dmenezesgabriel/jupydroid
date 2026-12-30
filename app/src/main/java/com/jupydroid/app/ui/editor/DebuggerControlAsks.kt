package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What one debugger control bar asks of a notebook: its six acts, as one value.
 *
 * [DebuggerControlBar] took eight parameters - `stepping`, these six acts and its modifier - and
 * the acts travel as this value while `stepping` stays a parameter because it is the one reading
 * the bar decides on: a step in flight disables every command but Terminate (ADR-0245, ADR-0246).
 *
 * ```
 * DebuggerControlBar(stepping = state.stepping, asks = DebuggerControlAsks(onContinue = { … }, …))
 * ```
 */
@Immutable
internal data class DebuggerControlAsks(
  /** `debugger:continue`. */
  val onContinue: () -> Unit,
  /** `debugger:stepOver`. */
  val onNext: () -> Unit,
  /** `debugger:stepInto`. */
  val onStepIn: () -> Unit,
  /** `debugger:stepOut`. */
  val onStepOut: () -> Unit,
  /** `debugger:terminate`, never disabled - the escape hatch while a step is stuck. */
  val onTerminate: () -> Unit,
  /** Shows the debugger panel, or null on a two-pane window that already draws it. */
  val onToggleVariables: (() -> Unit)? = null,
)
