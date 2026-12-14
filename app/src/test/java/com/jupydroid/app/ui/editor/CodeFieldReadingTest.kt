package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.EditorSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one code field shows is one value when it is read twice from the same cell.
 *
 * The parameter rule ([CellHeaderState]'s doc, ADR-0239) puts a field's values into one holder, and
 * Compose decides whether to skip the field by comparing that holder: two readings built at
 * different recompositions have to compare equal, or the field is reached every time its caller
 * recomposes.
 *
 * ```
 * assertEquals(CodeFieldReading(settings = settings), CodeFieldReading(settings = settings))
 * ```
 */
class CodeFieldReadingTest {
  @Test
  fun theSameFieldReadTwiceIsOneValue() {
    val first = CodeFieldReading(settings = EditorSettings(codeWrapEnabled = false), fieldName = "Console input")
    val second = CodeFieldReading(settings = EditorSettings(codeWrapEnabled = false), fieldName = "Console input")

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A cell that wraps is not a cell that scrolls, so the field is drawn again when the setting moves. */
  @Test
  fun aFieldDrawnWithOtherSettingsIsAnotherValue() {
    val wrapped = CodeFieldReading(settings = EditorSettings(codeWrapEnabled = true))
    val scrolled = CodeFieldReading(settings = EditorSettings(codeWrapEnabled = false))

    assertNotEquals(wrapped, scrolled)
  }

  /**
   * A caller with no language of its own - the spaces dialog's startup script - names neither a
   * highlighter nor typing rules. Both defaults have to be one value on both sides, so a field
   * nobody configured compares equal to itself.
   */
  @Test
  fun aFieldWithNoLanguageOfItsOwnIsOneValueEveryTime() {
    assertEquals(CodeFieldReading(), CodeFieldReading())
  }
}
