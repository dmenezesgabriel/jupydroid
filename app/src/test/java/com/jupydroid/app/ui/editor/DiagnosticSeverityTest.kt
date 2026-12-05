package com.jupydroid.app.ui.editor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Warning
import com.jupydroid.app.theme.DarkEditorPalette
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The LSP severity vocabulary as one table: a number from the protocol, the name a reader is
 * given, and the mark the gutter draws for it.
 *
 * Its point is the unknown number. The protocol defines 1-4 and reserves 5, so a server may send
 * anything; every site here has always read an unknown number as the default, error, and that
 * stays true as a value rather than as three separate `else` fallbacks.
 */
class DiagnosticSeverityTest {
  private val palette = DarkEditorPalette

  @Test
  fun eachProtocolNumberNamesItsVariant() {
    assertEquals(DiagnosticSeverity.ERROR, DiagnosticSeverity.of(SEVERITY_ERROR))
    assertEquals(DiagnosticSeverity.WARNING, DiagnosticSeverity.of(SEVERITY_WARNING))
    assertEquals(DiagnosticSeverity.INFORMATION, DiagnosticSeverity.of(SEVERITY_INFORMATION))
    assertEquals(DiagnosticSeverity.HINT, DiagnosticSeverity.of(SEVERITY_HINT))
  }

  @Test
  fun eachVariantCarriesItsProtocolName() {
    assertEquals("error", DiagnosticSeverity.ERROR.label)
    assertEquals("warning", DiagnosticSeverity.WARNING.label)
    assertEquals("information", DiagnosticSeverity.INFORMATION.label)
    assertEquals("hint", DiagnosticSeverity.HINT.label)
  }

  /** The number a server sends that this app does not know reads as the default, error. */
  @Test
  fun anUnknownNumberReadsAsError() {
    assertEquals(DiagnosticSeverity.ERROR, DiagnosticSeverity.of(99))
    assertEquals("error", DiagnosticSeverity.of(99).label)
    assertEquals(Icons.Outlined.Cancel, severityIcon(99))
    assertEquals(palette.diagnosticError, severityColour(99, palette))
  }

  @Test
  fun eachVariantDrawsItsOwnGlyph() {
    assertEquals(Icons.Outlined.Cancel, severityIcon(SEVERITY_ERROR))
    assertEquals(Icons.Outlined.Warning, severityIcon(SEVERITY_WARNING))
    assertEquals(Icons.Outlined.Info, severityIcon(SEVERITY_INFORMATION))
    assertEquals(Icons.Outlined.Lightbulb, severityIcon(SEVERITY_HINT))
  }

  @Test
  fun eachVariantDrawsItsOwnColour() {
    assertEquals(palette.diagnosticError, severityColour(SEVERITY_ERROR, palette))
    assertEquals(palette.diagnosticWarning, severityColour(SEVERITY_WARNING, palette))
    assertEquals(palette.diagnosticInformation, severityColour(SEVERITY_INFORMATION, palette))
    assertEquals(palette.diagnosticHint, severityColour(SEVERITY_HINT, palette))
  }
}
