package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What a cell's diagnostics say aloud - the field states them because the gutter mark is a
 * painted square TalkBack cannot reach, so this string *is* the diagnostic for a screen reader.
 *
 * CodeMirror announces its lint-gutter entries the same way: severity first, then the message,
 * then who raised it.
 */
class DiagnosticSummaryTest {
  private fun diagnostic(severity: Int, source: String? = "pyflakes") = CellDiagnostic(
    line = 2,
    start = 0,
    end = 8,
    severity = severity,
    code = "E305",
    source = source,
    message = "undefined name 'x'",
  )

  @Test
  fun aFindingReadsSeverityThenMessageThenItsSource() {
    assertEquals(
      "diagnostic on line 2: warning, undefined name 'x' (pyflakes)",
      diagnosticSummary(listOf(diagnostic(SEVERITY_WARNING))),
    )
  }

  /** Without a source there is no attribution, and the sentence ends at the message. */
  @Test
  fun aFindingWithoutASourceNamesNone() {
    assertEquals(
      "diagnostic on line 2: hint, undefined name 'x'",
      diagnosticSummary(listOf(diagnostic(SEVERITY_HINT, source = null))),
    )
  }

  @Test
  fun findingsAreJoinedInTheOrderTheyArrived() {
    assertEquals(
      "diagnostic on line 2: error, undefined name 'x' (pyflakes); " +
        "diagnostic on line 2: information, undefined name 'x' (pyflakes)",
      diagnosticSummary(listOf(diagnostic(SEVERITY_ERROR), diagnostic(SEVERITY_INFORMATION))),
    )
  }

  /** A number the protocol does not define reads as the default, error - as the mark does. */
  @Test
  fun anUnknownSeverityReadsAsError() {
    assertEquals(
      "diagnostic on line 2: error, undefined name 'x' (pyflakes)",
      diagnosticSummary(listOf(diagnostic(99))),
    )
  }
}
