package com.jupydroid.app.ui.terminal

import androidx.compose.runtime.Immutable

/**
 * What the extra-keys row asks its caller: the two modifier taps, a key sent to the shell, and text
 * typed into the field the symbol keys edit.
 *
 * [TerminalExtraKeysRow] took these four acts beside its latches. They travel as one value because the
 * screen that owns the view model and the field already holds them (ADR-0246).
 *
 * ```
 * TerminalExtraKeysAsks(
 *   onTapModifier = viewModel::tapModifier,
 *   onLongPressModifier = viewModel::longPressModifier,
 *   onKey = viewModel::type,
 *   onTypeText = { text -> inputState.edit { replace(0, 0, text) } },
 * )
 * ```
 */
@Immutable
data class TerminalExtraKeysAsks(
  val onTapModifier: (TerminalModifierKey) -> Unit,
  val onLongPressModifier: (TerminalModifierKey) -> Unit,
  val onKey: (String) -> Unit,
  val onTypeText: (String) -> Unit,
)
