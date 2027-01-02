package com.jupydroid.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * One settings stepper's readings are one value when the same row is read twice.
 *
 * [SettingsStepperRow] took nine parameters - these seven readings and its two acts - and the
 * readings travel as [SettingsStepperReading] while the acts stay parameters (ADR-0245).
 *
 * ```
 * SettingsStepperRow(reading = SettingsStepperReading(label = CODE_FONT_SIZE, …), onIncrease = …)
 * ```
 */
class SettingsStepperReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The label and unit are what the row shows beside its value. */
  @Test
  fun anotherLabelUnitOrValueIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(label = AUTOSAVE_INTERVAL))
    assertNotEquals(reading(), reading().copy(unit = "s"))
    assertNotEquals(reading(), reading().copy(value = 17))
  }

  /** The bounds decide which stepper keys disable themselves. */
  @Test
  fun anotherBoundIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(minimum = 11))
    assertNotEquals(reading(), reading().copy(maximum = 23))
  }

  /** Each stepper key's accessible name is part of what the row draws. */
  @Test
  fun anotherKeyDescriptionIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(decreaseDescription = DECREASE_AUTOSAVE_INTERVAL))
    assertNotEquals(reading(), reading().copy(increaseDescription = INCREASE_AUTOSAVE_INTERVAL))
  }

  private fun reading() = SettingsStepperReading(
    label = CODE_FONT_SIZE,
    value = 16,
    unit = "sp",
    minimum = 10,
    maximum = 22,
    decreaseDescription = DECREASE_CODE_FONT_SIZE,
    increaseDescription = INCREASE_CODE_FONT_SIZE,
  )
}
