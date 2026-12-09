package com.jupydroid.app.ui.editor

/**
 * An IPython notebook cell is not pure Python: a line may be a magic (`%pip install …`) or a shell
 * escape (`!pip …`), which a Python parser rejects. The language server is sent the cell's text
 * with those lines masked as comments of the *same length* on the *same line*, so every position
 * the virtual document maps still names the same character and the server parses Python.
 *
 * The rule is IPython's own `TransformerManager`, which splits a cell by lines and treats a leading
 * `%`/`!` as a magic independently of string state: a `%pip` inside a triple-quoted string is
 * masked here too, exactly as IPython would have run it as a magic. A cell magic's body is left
 * alone - its language is the magic's, not Python's, and no report carries one.
 *
 * The mask is `# ` rather than `#`: pycodestyle answers `E265 block comment should start with
 * '# '` for `#pip`, which would trade one false mark for another.
 */

/** [this] with every leading `%`/`!` sent as `# `, line count and columns unchanged. */
internal fun String.withoutIpythonMagics(): String {
  val lines = split('\n')
  return lines.joinToString("\n") { line -> line.maskedMagicLine() }
}

/**
 * [this] line with a leading `%`/`!` sent as `# `, or itself when it starts with neither. The second
 * character becomes a space so the masked line is a comment pycodestyle accepts
 * (`E265 block comment should start with '# '`), and neither length nor any later column moves.
 */
private fun String.maskedMagicLine(): String {
  val at = indexOfFirst { !it.isWhitespace() }
  if (!isMagicAt(at)) return this
  return maskedAt(at)
}

/** [this] line with its magic sigil at [character] replaced by `#`, the next character a space. */
private fun String.maskedAt(character: Int): String {
  val masked = replaceRange(character, character + 1, "#")
  if (character + 1 >= masked.length) return masked
  return masked.replaceRange(character + 1, character + 2, " ")
}

/**
 * [edited] - a cell's source sliced from a formatting or rename reply - with the lines [this] sent
 * as masked magics restored from [this]. The server's reply is in the masked coordinates, so a
 * line it rewrote would otherwise turn `%pip install x` into `#pip install x` in the editor.
 *
 * Null when the reply changed the cell's line count: a masked line then has no line to map back to,
 * so the caller refuses the reply rather than guessing. A cell with no magic line is returned as
 * the server wrote it.
 */
internal fun String.withIpythonMagicsKept(edited: String): String? {
  if (!hasIpythonMagicLine()) return edited
  return restoredMagicLines(edited)
}

/** [edited] with [this]'s magic lines restored, or null when the reply changed the line count. */
private fun String.restoredMagicLines(edited: String): String? {
  val original = split('\n')
  val editedLines = edited.split('\n')
  if (original.size != editedLines.size) return null
  val lines = editedLines.mapIndexed { index, line -> original[index].takeIf(String::isIpythonMagicLine) ?: line }
  return lines.joinToString("\n")
}

/** Whether this line's first non-space character is IPython's `%` or `!`. */
private fun String.isIpythonMagicLine(): Boolean = isMagicAt(indexOfFirst { !it.isWhitespace() })

/** Whether [character] - a line's first non-space index - is one IPython would treat as a magic. */
private fun String.isMagicAt(character: Int): Boolean =
  character >= 0 && (this[character] == '%' || this[character] == '!')

/** Whether any line of this source is a masked magic. */
private fun String.hasIpythonMagicLine(): Boolean {
  val lines = split('\n')
  return lines.any(String::isIpythonMagicLine)
}
