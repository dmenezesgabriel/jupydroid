package com.jupydroid.app.ui.settings

import androidx.compose.runtime.Immutable

/**
 * What one settings stepper row draws: its label, its value and bounds, and the two accessible
 * key names, as one value.
 *
 * [SettingsStepperRow] took nine parameters - these seven readings and its two acts - and the
 * readings travel as this value while the acts stay parameters (ADR-0239).
 *
 * ```
 * SettingsStepperRow(reading = SettingsStepperReading(label = CODE_FONT_SIZE, …), onIncrease = …)
 * ```
 */
@Immutable
internal data class SettingsStepperReading(
  /** The row's name beside its current value. */
  val label: String,
  /** The current numeric value shown between the two keys. */
  val value: Int,
  /** The unit suffix appended to the value (`sp`, `s`). */
  val unit: String,
  /** The value at or below which the decrease key disables itself. */
  val minimum: Int,
  /** The value at or above which the increase key disables itself. */
  val maximum: Int,
  /** The decrease key's accessible name. */
  val decreaseDescription: String,
  /** The increase key's accessible name. */
  val increaseDescription: String,
)
