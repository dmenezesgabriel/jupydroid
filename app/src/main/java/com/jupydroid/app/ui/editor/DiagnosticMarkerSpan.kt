package com.jupydroid.app.ui.editor

/**
 * What VS Code's `_createDecorationRange` makes of the raw range before it is decorated
 * (`markerDecorationsService.ts:190-224`): the drawable span as an [IntRange] into [text],
 * or null when nothing drawable survives.
 *
 * - a **hint** never spans lines: it renders `start + 2`, the three dots the `dotdotdot`
 *   SVG draws, clamped to its line's end (`model.validateRange` does that part);
 * - an **empty** range grows to the word it sits in (`model.getWordAtPosition`), unless it
 *   lands at or past the line's last non-whitespace character - "behind eol" - where VS
 *   Code keeps it and renders it one character wide;
 * - a **whole-line** marker - the range is its line's content, with or without the newline
 *   - loses its leading indent (VS Code's `startColumn == 1 && endColumn == MAX` trim);
 * - a range that crosses into the next line's content is none of these - no trimming.
 *
 * Its own file because it is arithmetic on the cell's text, not drawing: the squiggle's wave
 * and the hint's dots are [diagnosticSquiggles]' business, and this answers only *what span*.
 */
internal fun normalizeDiagnosticRange(text: CharSequence, start: Int, end: Int, severity: Int): IntRange? {
  val from = start.coerceIn(0, text.length)
  val to = end.coerceIn(from, text.length)
  val span = when (markerShapeOf(text, from, to, DiagnosticSeverity.of(severity))) {
    MarkerShape.HINT -> from until minOf(from + HINT_SPAN, lineEnd(text, from))
    MarkerShape.CARET -> caretSpanOf(text, from)
    MarkerShape.WHOLE_LINE -> (firstNonWhitespace(text, from, to) ?: from) until to
    MarkerShape.VERBATIM -> from until to
  }
  return span.takeIf { !it.isEmpty() }
}

/** The four shapes above, as a value, so what each yields is a `when` with no fallback arm. */
private enum class MarkerShape { HINT, CARET, WHOLE_LINE, VERBATIM }

private fun markerShapeOf(text: CharSequence, start: Int, end: Int, severity: DiagnosticSeverity): MarkerShape =
  when (severity) {
    DiagnosticSeverity.HINT -> MarkerShape.HINT
    DiagnosticSeverity.ERROR, DiagnosticSeverity.WARNING, DiagnosticSeverity.INFORMATION ->
      rangeShapeOf(text, start, end)
  }

private fun rangeShapeOf(text: CharSequence, start: Int, end: Int): MarkerShape {
  if (start == end) return MarkerShape.CARET
  val endOfLine = lineEnd(text, start)
  val wholeLine = start == lineStart(text, start) && end >= endOfLine && end <= endOfLine + 1
  return MarkerShape.WHOLE_LINE.takeIf { wholeLine } ?: MarkerShape.VERBATIM
}

/** An empty marker's span: its word, or the one character it keeps behind the line's code. */
private fun caretSpanOf(text: CharSequence, at: Int): IntRange {
  val word = wordAtCaretOrNull(text, at)
  if (word != null) return word.first until word.last + 1
  return at until minOf(at + 1, text.length)
}

private fun wordAtCaretOrNull(text: CharSequence, at: Int): IntRange? {
  val lastCode = lastNonWhitespaceOnLine(text, at)
  val word = wordAround(text, at)
  return word?.takeIf { lastCode != null && at <= lastCode }
}

private fun lineStart(text: CharSequence, offset: Int): Int = text.lastIndexOf('\n', offset - 1) + 1

private fun lineEnd(text: CharSequence, offset: Int): Int {
  val at = text.indexOf('\n', offset)
  return at.takeIf { it >= 0 } ?: text.length
}

private fun firstNonWhitespace(text: CharSequence, start: Int, end: Int): Int? =
  (start until end).firstOrNull { !text[it].isWhitespace() }

private fun lastNonWhitespaceOnLine(text: CharSequence, offset: Int): Int? {
  val end = lineEnd(text, offset)
  return (end - 1 downTo lineStart(text, offset)).firstOrNull { !text[it].isWhitespace() }
}

/** The identifier span containing [offset] - VS Code's `getWordAtPosition` for Python. */
private fun wordAround(text: CharSequence, offset: Int): IntRange? {
  if (offset >= text.length || !text[offset].isPythonWordChar()) return null
  var first = offset
  var last = offset
  while (first > 0 && text[first - 1].isPythonWordChar()) first--
  while (last + 1 < text.length && text[last + 1].isPythonWordChar()) last++
  return first..last
}

private fun Char.isPythonWordChar(): Boolean = isLetterOrDigit() || this == '_'

/** `start + 2` - VS Code's room for the hint's three dots. */
private const val HINT_SPAN = 2
