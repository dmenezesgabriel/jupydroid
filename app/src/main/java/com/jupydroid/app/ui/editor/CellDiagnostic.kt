package com.jupydroid.app.ui.editor

/**
 * One language-server diagnostic mapped onto its cell: the one-based [line] its range starts
 * on (CodeMirror's own convention for where a lint-gutter icon lands on a multi-line range),
 * the LSP severity number (1 error, 2 warning, 3 information, 4 hint), what it says, and the
 * cell-local code-unit span the squiggle underlines - [start], [end) into the cell's own
 * source. The span is resolved against the text the server last saw: a line edited since the
 * push keeps the span it was published with, exactly as [line] keeps its number - the marks
 * drift together until the next publish replaces them.
 */
data class CellDiagnostic(
  val line: Int,
  val start: Int,
  val end: Int,
  val severity: Int,
  val code: String?,
  val source: String?,
  val message: String,
)

/** The LSP `DiagnosticSeverity` numbers, named once for every `when` the UI runs. */
const val SEVERITY_ERROR = 1
const val SEVERITY_WARNING = 2
const val SEVERITY_INFORMATION = 3
const val SEVERITY_HINT = 4

/**
 * The severity vocabulary as one table: the number the protocol sends and the name a reader is
 * given. The glyph and the colour hang off [DiagnosticSeverity] where they are drawn, because
 * those are the theme's, not the protocol's.
 *
 * **The number is resolved once, here, rather than matched at each site.** The protocol defines
 * 1-4 and reserves 5, so a server may send anything; every site has always read an unknown number
 * as the default, error, and that is now [of]'s answer rather than three separate `else`
 * fallbacks. A `when` over this enum needs no `else`, so a fifth severity becomes a compile error
 * at each site instead of silently drawing as an error.
 *
 * ```
 * DiagnosticSeverity.of(diagnostic.severity).label   // "warning"
 * ```
 */
internal enum class DiagnosticSeverity(val lspNumber: Int, val label: String) {
  ERROR(SEVERITY_ERROR, "error"),
  WARNING(SEVERITY_WARNING, "warning"),
  INFORMATION(SEVERITY_INFORMATION, "information"),
  HINT(SEVERITY_HINT, "hint"),
  ;

  companion object {
    /** The severity [number] names, or [ERROR] for a number the protocol does not define. */
    fun of(number: Int): DiagnosticSeverity = entries.firstOrNull { it.lspNumber == number } ?: ERROR
  }
}

/**
 * What a cell's diagnostics read as - the gutter mark is a painted square TalkBack cannot
 * reach, so the field states them: `"diagnostic on line 2: error, undefined name 'x'
 * (pyflakes)"`, entries joined `"; "`. CodeMirror announces its lint gutter entries the same
 * way - severity first, then the message.
 */
internal fun diagnosticSummary(diagnostics: List<CellDiagnostic>): String =
  diagnostics.joinToString("; ") { diagnostic ->
    val severity = DiagnosticSeverity.of(diagnostic.severity).label
    val at = "diagnostic on line ${diagnostic.line}: $severity, ${diagnostic.message}"
    diagnostic.source?.let { "$at ($it)" } ?: at
  }
