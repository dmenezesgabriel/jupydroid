package com.jupydroid.app.ui

import androidx.compose.runtime.Immutable

/**
 * What the save-before-close gate reads from its screen: whether a save is owed, whether system Back
 * reaches the gate at all, and the name the ask shows. Values only - the acts stay parameters of
 * [SaveBeforeCloseGate] (ADR-0245).
 *
 * ```
 * SaveBeforeCloseGate(
 *   reading = SaveBeforeCloseReading(dirty = state.dirty, backAsks = state.dirty, title = state.name),
 *   saveNow = viewModel::saveNow,
 *   discardChanges = viewModel::discardChanges,
 *   onClose = onBack,
 * )
 * ```
 */
@Immutable
data class SaveBeforeCloseReading(
  /** Whether the document owes a write, so leaving asks first. */
  val dirty: Boolean,
  /** The screen's own call about whether Back reaches the gate - see [SaveBeforeCloseGate]. */
  val backAsks: Boolean,
  /** The document's name, shown in the ask. */
  val title: String,
)
