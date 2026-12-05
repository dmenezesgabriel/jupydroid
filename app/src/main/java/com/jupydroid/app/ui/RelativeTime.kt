package com.jupydroid.app.ui

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dayFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")

private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3_600L
private const val SECONDS_PER_DAY = 86_400L
private const val SECONDS_PER_WEEK = 604_800L

/** One band of an age: every age under [limit] reads as [text]. */
private class AgeBand(val limit: Long, val text: (Long) -> String)

/**
 * The bands in reading order, the narrowest first - one row per phrasing, so a new one is a row
 * rather than an arm. An age past the last row is the date itself.
 */
private val AGE_BANDS: List<AgeBand> = listOf(
  AgeBand(SECONDS_PER_MINUTE) { "just now" },
  AgeBand(SECONDS_PER_HOUR) { "${it / SECONDS_PER_MINUTE}m ago" },
  AgeBand(SECONDS_PER_DAY) { "${it / SECONDS_PER_HOUR}h ago" },
  AgeBand(2 * SECONDS_PER_DAY) { "Yesterday" },
  AgeBand(SECONDS_PER_WEEK) { "${it / SECONDS_PER_DAY}d ago" },
)

/** Human-readable age for a notebook's [updatedAt], e.g. "5m ago", "Yesterday". */
fun relativeTime(updatedAt: Instant, now: Instant, zone: ZoneId = ZoneId.systemDefault()): String {
  val seconds = Duration.between(updatedAt, now).seconds
  val band = AGE_BANDS.firstOrNull { seconds < it.limit }
  if (band != null) return band.text(seconds)
  return updatedAt.atZone(zone).format(dayFormatter)
}
