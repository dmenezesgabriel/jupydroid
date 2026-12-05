package com.jupydroid.app.ui.settings

import java.util.Locale

private const val BYTES_PER_STEP = 1024.0

/**
 * [bytes] as a person reads a size: whole bytes under 1 KB, then one decimal of KB or MB (powers of 1024).
 * The root locale keeps the decimal separator a point, so the text a test reads is the one every device shows.
 *
 * ```
 * byteSizeText(2_970) // "2.9 KB"
 * ```
 */
internal fun byteSizeText(bytes: Long): String {
  if (bytes < BYTES_PER_STEP) return "$bytes B"
  val (divisor, unit) = when (bytes < BYTES_PER_STEP * BYTES_PER_STEP) {
    true -> BYTES_PER_STEP to "KB"
    false -> BYTES_PER_STEP * BYTES_PER_STEP to "MB"
  }
  return oneDecimal(bytes / divisor, unit)
}

private fun oneDecimal(value: Double, unit: String): String = String.format(Locale.ROOT, "%.1f %s", value, unit)
