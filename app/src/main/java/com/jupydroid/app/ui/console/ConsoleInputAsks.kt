package com.jupydroid.app.ui.console

import androidx.compose.runtime.Immutable

/**
 * What the Console's input row asks its caller: submitting an entry, the prompt's edits, and the two
 * history steps.
 *
 * [ConsoleInputRow] took these four acts beside its state and its reading. They travel as one value
 * because the Console's own view model already holds them (ADR-0240). The three acts a caller may
 * leave unwired each default to one no-op value.
 *
 * ```
 * ConsoleInputAsks(onSubmit = viewModel::submit, onSourceEdited = viewModel::inputEdited)
 * ```
 */
@Immutable
data class ConsoleInputAsks(
  val onSubmit: () -> Unit,
  val onSourceEdited: (String) -> Unit = {},
  val onRecallPreviousEntry: () -> Unit = {},
  val onRecallNextEntry: () -> Unit = {},
)
