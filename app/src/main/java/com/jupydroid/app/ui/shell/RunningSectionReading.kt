package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable

/**
 * What one running section draws: the four readings [RunningSection] is told, as one value.
 *
 * [RunningSection] was told eight things - these four, its two acts and its two composable slots -
 * and the readings are one value so two reads of the same section compare equal (ADR-0239). The
 * acts and slots stay parameters because they are what the section does rather than what it shows.
 *
 * ```
 * RunningSection(reading = RunningSectionReading(title = "Open Tabs", …), onToggle = …, onBulk = …)
 * ```
 */
@Immutable
internal data class RunningSectionReading(
  /** The section's name, shown in its accordion header. */
  val title: String,
  /** The sections whose rows are hidden - the fold state. */
  val collapsed: List<String>,
  /** The bulk action's label, which is also what its confirmation button says. */
  val bulkLabel: String,
  /** Whether the bulk action has anything to act on. */
  val bulkEnabled: Boolean,
)
