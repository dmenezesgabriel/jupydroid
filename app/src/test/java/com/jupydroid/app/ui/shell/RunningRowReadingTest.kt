package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one running row draws is one value when the same row is read twice.
 *
 * [RunningRow] was told seven things - five readings and two acts - and the readings now travel as
 * [RunningRowReading] while the acts stay parameters, so two reads of the same row compare equal
 * and Compose still skips the row (ADR-0245).
 *
 * ```
 * RunningRow(reading = RunningRowReading(label = "notes.ipynb", …), onOpen = …, onShutdown = …)
 * ```
 */
class RunningRowReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = rowReading()
    val second = rowReading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The row's label is what it draws and what its open description names, so another label is another reading. */
  @Test
  fun aRowForAnotherLabelIsAnotherReading() {
    assertNotEquals(rowReading(), rowReading(label = "other.ipynb"))
  }

  /** A row whose shutdown changes its section-qualified description is a different reading. */
  @Test
  fun aRowWhoseShutdownNamesSomethingElseIsAnotherReading() {
    assertNotEquals(rowReading(), rowReading(shutdownDescription = "Shut Down Kernel: other.ipynb"))
  }

  /** The five values one running row hands its composable, rebuilt from the same references. */
  private fun rowReading(label: String = "notes.ipynb", shutdownDescription: String = "Close: notes.ipynb") =
    RunningRowReading(
      icon = Icons.AutoMirrored.Filled.MenuBook,
      label = label,
      detail = "(k1)",
      openDescription = "Open tab: $label",
      shutdownDescription = shutdownDescription,
    )
}
