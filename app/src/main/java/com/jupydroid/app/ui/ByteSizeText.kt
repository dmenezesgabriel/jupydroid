package com.jupydroid.app.ui

import java.util.Locale
import kotlin.math.pow

private const val BYTES_PER_STEP = 1024.0

/** A unit a size is phrased in above whole bytes: the [name] it reads with, and the [divisor] it counts. */
private data class SizeUnit(val name: String, val divisor: Double)

/**
 * The units above whole bytes, narrowest first: index 0 is KB, so a row's divisor is
 * `1024^(index + 1)`. A new unit is a row here, not another arm somewhere else.
 *
 * TB is the widest: a Space that grew past it keeps counting in TB rather than minting a unit no
 * device will hold.
 */
private val SIZE_UNITS: List<SizeUnit> = listOf("KB", "MB", "GB", "TB").mapIndexed { index, name ->
  SizeUnit(name, BYTES_PER_STEP.pow(index + 1))
}

/**
 * [bytes] as a person reads a size: whole bytes under 1 KB, then one decimal of the last unit it
 * reaches (powers of 1024). The root locale keeps the decimal separator a point, so the text a test
 * reads is the one every device shows.
 *
 * ```
 * byteSizeText(2_970)          // "2.9 KB"
 * byteSizeText(1_073_741_824)  // "1.0 GB"
 * ```
 */
internal fun byteSizeText(bytes: Long): String {
  if (bytes < BYTES_PER_STEP) return "$bytes B"
  val unit = SIZE_UNITS.last { bytes >= it.divisor }
  return oneDecimal(bytes / unit.divisor, unit.name)
}

private fun oneDecimal(value: Double, unit: String): String = String.format(Locale.ROOT, "%.1f %s", value, unit)
