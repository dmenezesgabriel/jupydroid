package com.jupydroid.app.ui.console

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.IndentUnit

/**
 * What the Console's input row reads: whether an entry is running, and the editor settings the
 * prompt takes its brackets, indent and symbol row from.
 *
 * The defaults are the row's own before it took readings, so an unset row draws as it always did
 * (ADR-0239). Flat scalars rather than an `EditorSettings`, so the row reads no settings object.
 *
 * ```
 * ConsoleInputReading(running = false, autoClosingBrackets = true)
 * ```
 */
@Immutable
data class ConsoleInputReading(
  val running: Boolean = false,
  val autoClosingBrackets: Boolean = true,
  val indentUnit: IndentUnit = IndentUnit.SPACES_4,
  val symbolRowShown: Boolean = true,
)
