package com.jupydroid.app.syntax

/**
 * Shell, hand-lexed after the mode JupyterLab loads for `text/x-sh`: CodeMirror's legacy `shell`
 * (`@codemirror/legacy-modes@6.5.2 mode/shell.js`), itself a hand tokenizer rather than a grammar.
 *
 * Not ANTLR like [PythonSyntax] for the reason [JsonSyntax] gives: this scans and never fails, so
 * a half-written script still renders. The reference's classes land on the kinds a cell already
 * colours - `keyword` and `atom` on [SyntaxKind.KEYWORD], its command list (`builtin`) on
 * [SyntaxKind.FUNCTION], a backquote (`quote`) on [SyntaxKind.STRING], the shebang (`meta`) on
 * [SyntaxKind.COMMENT] - and an expansion or an assignment's name (`def`) is a
 * [SyntaxKind.VARIABLE]. Its `-flag` (`attribute`) and here-document classes have no colour here.
 *
 * ```
 * ShellSyntax().spansOf("echo \"\$HOME\"")
 * ```
 */
class ShellSyntax : SyntaxHighlighter {
  override fun spansOf(source: String): List<SyntaxSpan> = ShellScan(source).spans()
}

/** One pass over [source], left to right; [at] is where the next token starts. */
private class ShellScan(private val source: String) {
  private val found = mutableListOf<SyntaxSpan>()
  private var at = 0

  fun spans(): List<SyntaxSpan> {
    while (at < source.length) step()
    return found
  }

  private fun step() {
    val ch = source[at]
    if (ch == '\\') {
      at = minOf(at + 2, source.length)
      return
    }
    if (ch == '$') {
      expansion()
      return
    }
    scanningFrom(ch)
  }

  /**
   * The rest of [step]'s dispatch, split at the return cap rather than into three policies: a
   * quote is scanned whole, and anything else is a word or a lone character.
   */
  private fun scanningFrom(ch: Char) {
    if (ch == '\'' || ch == '`') {
      quoted(ch)
      return
    }
    if (ch == '"') {
      doubleQuoted()
      return
    }
    punctuationOrWord(ch)
  }

  /** A comment where a word could begin, a word where one can, and a lone character otherwise. */
  private fun punctuationOrWord(ch: Char) {
    // Bash reads `a#b` as one word: `#` opens a comment only where a word could begin.
    val atWordStart = at == 0 || source[at - 1].isWhitespace() || source[at - 1] in WORD_BREAKS
    if (ch == '#' && atWordStart) {
      comment()
      return
    }
    if (ch.isShellWordChar()) {
      word()
      return
    }
    at++
  }

  /** `'…'` and `` `…` `` to their closing mark, or to the end; neither colours what is inside. */
  private fun quoted(mark: Char) {
    val close = source.indexOf(mark, at + 1)
    val end = (close + 1).takeIf { close >= 0 } ?: source.length
    add(at, end, SyntaxKind.STRING)
    at = end
  }

  /** `"…"`, split around each expansion in it - the reference's `tokenString` hands `$` to `tokenDollar`. */
  private fun doubleQuoted() {
    var segment = at
    at++
    while (at < source.length && source[at] != '"') {
      val expansionHere = source[at] == '$' && at + 1 < source.length && source[at + 1].opensExpansion()
      if (!expansionHere) {
        at = minOf(at + escapedStep(source[at]), source.length)
        continue
      }
      add(segment, at, SyntaxKind.STRING)
      expansion()
      segment = at
    }
    at = minOf(at + 1, source.length)
    add(segment, at, SyntaxKind.STRING)
  }

  private fun comment() {
    val newline = source.indexOf('\n', at)
    val end = newline.takeIf { it >= 0 } ?: source.length
    add(at, end, SyntaxKind.COMMENT)
    at = end
  }

  /** `$name`, `$1`, `$?` and the rest of the specials, or `${…}`; a `$` alone is still marked. */
  private fun expansion() {
    val start = at
    at++
    val next = source.getOrNull(at)
    if (next == '{') {
      val close = source.indexOf('}', at)
      at = (close + 1).takeIf { close >= 0 } ?: source.length
      add(start, at, SyntaxKind.VARIABLE)
      return
    }
    val special = next != null && (next.isDigit() || next in SPECIAL_PARAMETERS)
    at = (at + 1).takeIf { special } ?: skipWhile(at) { it.isLetterOrDigit() || it == '_' }
    add(start, at, SyntaxKind.VARIABLE)
  }

  /** A word, which is an assignment's name before `=`, a number when all digits, or a listed name. */
  private fun word() {
    val start = at
    at = skipWhile(at) { it.isShellWordChar() }
    val text = source.substring(start, at)
    val assignable = source.getOrNull(at) == '=' && ASSIGNABLE.matches(text)
    val kind = SyntaxKind.VARIABLE.takeIf { assignable }
      ?: SyntaxKind.NUMBER.takeIf { text.all { char -> char.isDigit() } }
      ?: SyntaxKind.KEYWORD.takeIf { text in KEYWORDS }
      ?: SyntaxKind.FUNCTION.takeIf { text in COMMANDS }
      ?: return
    add(start, at, kind)
  }

  private fun skipWhile(from: Int, accept: (Char) -> Boolean): Int {
    var end = from
    while (end < source.length && accept(source[end])) end++
    return end
  }

  private fun add(start: Int, end: Int, kind: SyntaxKind) {
    if (end > start) found.add(SyntaxSpan(start, end, kind))
  }
}

/** The reference's `eatWhile(/[\w-]/)`: a word may carry a dash, as `my-tool` does. */
private fun Char.isShellWordChar(): Boolean = isLetterOrDigit() || this == '_' || this == '-'

private fun Char.opensExpansion(): Boolean =
  isLetterOrDigit() || this == '_' || this == '{' || this in SPECIAL_PARAMETERS

private const val WORD_BREAKS = ";|&()"

private const val SPECIAL_PARAMETERS = "?@#$!*-"

private val ASSIGNABLE = Regex("[A-Za-z_][A-Za-z0-9_]*")

/**
 * The reference's `commonKeywords` and `commonAtoms`, plus `case`: its list closes a `case` with
 * `esac` but never opens one, and a reader would not colour the two apart.
 */
private val KEYWORDS = setOf(
  "if", "then", "do", "else", "elif", "while", "until", "for", "in", "esac", "fi", "fin", "fil",
  "done", "exit", "set", "unset", "export", "function", "case", "true", "false",
)

/** How far one character moves the scan inside a double-quoted string: a backslash skips its pair. */
private fun escapedStep(character: Char): Int = 2.takeIf { character == '\\' } ?: 1

/** The reference's `commonCommands`, verbatim. */
private val COMMANDS = setOf(
  "ab", "awk", "bash", "beep", "cat", "cc", "cd", "chown", "chmod", "chroot", "clear", "cp", "curl", "cut",
  "diff", "echo", "find", "gawk", "gcc", "get", "git", "grep", "hg", "kill", "killall", "ln", "ls", "make",
  "mkdir", "openssl", "mv", "nc", "nl", "node", "npm", "ping", "ps", "restart", "rm", "rmdir", "sed",
  "service", "sh", "shopt", "shred", "source", "sort", "sleep", "ssh", "start", "stop", "su", "sudo", "svn",
  "tee", "telnet", "top", "touch", "vi", "vim", "wall", "wc", "wget", "who", "write", "yes", "zsh",
)
