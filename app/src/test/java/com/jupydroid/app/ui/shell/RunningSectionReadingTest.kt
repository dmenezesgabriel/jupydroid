package com.jupydroid.app.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one running section draws is one value when the same section is read twice.
 *
 * [RunningSection] was told eight things - four readings, two acts and two composable slots - and
 * the readings now travel as [RunningSectionReading] while the rest stay parameters (ADR-0245).
 *
 * ```
 * RunningSection(reading = RunningSectionReading(title = "Open Tabs", …), onToggle = …, onBulk = …)
 * ```
 */
class RunningSectionReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = sectionReading()
    val second = sectionReading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The fold is rebuilt as a new list with the same names, and the reading still compares equal. */
  @Test
  fun aFoldRebuiltFromTheSameNamesIsTheSameReading() {
    assertEquals(
      sectionReading(collapsed = listOf("Open Tabs", "Terminals")),
      sectionReading(collapsed = listOf("Open Tabs", "Terminals")),
    )
  }

  /** Whether the bulk action is enabled is one reading of the section, so flipping it is another value. */
  @Test
  fun anEmptySectionIsAnotherReading() {
    assertNotEquals(sectionReading(), sectionReading(bulkEnabled = false))
  }

  /** The four readings one running section hands its composable, rebuilt from the same values. */
  private fun sectionReading(collapsed: List<String> = listOf("Open Tabs"), bulkEnabled: Boolean = true) =
    RunningSectionReading(
      title = "Open Tabs",
      collapsed = collapsed,
      bulkLabel = "Close All",
      bulkEnabled = bulkEnabled,
    )
}
