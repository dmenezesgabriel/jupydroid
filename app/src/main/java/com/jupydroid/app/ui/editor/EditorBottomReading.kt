package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.EditorSettings

/**
 * What the notebook's bottom bar is told: the four values its three branches draw by, as one value.
 *
 * [EditorBottomBars] took seven parameters - this notebook's state, the settings it draws with, the
 * focused cell's input and whether a side panel is already up - and they are one thing: what one
 * screen hands the bar along its bottom edge. Values only, so two readings built from one screen
 * compare equal and a bar whose notebook has not changed is skipped ([CellHeaderState]'s rule,
 * ADR-0239). [EditorScreen] builds it beside the acts that stay parameters.
 *
 * The input is the one member that is not plain data: it is the screen's own `remember`ed
 * [FocusedCellInput], and its own state is read where the row reads it. Carried as the instance the
 * screen holds, for [CodeFieldReading]'s reason - a fresh one per reading would make every reading
 * unequal - which is why it has no default here.
 *
 * ```
 * EditorBottomBars(reading = EditorBottomReading(state = state, input = input), viewModel = …)
 * ```
 */
@Immutable
data class EditorBottomReading(
  /** The open notebook: the mode and selection the rule reads, and what each bar draws. */
  val state: EditorUiState,
  /**
   * The app-wide editor preferences - `symbolRowShown` picks the row, `accessKernelHistory` decides
   * whether its history pair is offered.
   */
  val settings: EditorSettings,
  /** The focused cell's field, which the symbol row types into - see [FocusedCellInput]. */
  val input: FocusedCellInput,
  /**
   * Whether a side panel already shows the call stack and variables - see [DebuggerControlBar],
   * whose own toggle is null on such a window.
   */
  val twoPane: Boolean = false,
)
