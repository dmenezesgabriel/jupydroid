package com.jupydroid.app.syntax

import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution

/**
 * The text each highlighter's property is fed, one entry per language (ADR-0211).
 *
 * A cell is edited constantly, so half-written text is the normal case rather than an edge case:
 * every vocabulary carries the unterminated quote, the stray sigil, the fence that never closes and
 * the character outside ASCII, because those are the inputs a span list must still bound. Fragments
 * are glued by a separator drawn with them, so a keyword can end up touching a name and a quote can
 * end up swallowing the rest of the line - both shapes a keyboard produces on the way to a finished
 * one.
 */

/** One language's inputs, named so a failure says which highlighter produced it. */
internal class SyntaxSources(
  val name: String,
  val highlighter: SyntaxHighlighter,
  /**
   * Whether a span may sit inside another. Markdown's does on purpose - a heading's span carries
   * the emphasis written inside it - and the token lexers emit tokens, which never overlap.
   */
  val nests: Boolean,
  val sources: Generator<String>,
)

internal fun syntaxSources(): List<SyntaxSources> = listOf(
  SyntaxSources("python", PythonSyntax(), nests = false, sources = joined(PYTHON)),
  SyntaxSources("markdown", MarkdownSyntax(), nests = true, sources = joined(MARKDOWN)),
  SyntaxSources("json", JsonSyntax(), nests = false, sources = joined(JSON)),
  SyntaxSources("shell", ShellSyntax(), nests = false, sources = joined(SHELL)),
  SyntaxSources("ipython", IPythonSyntax(), nests = false, sources = joined(IPYTHON)),
)

/** Zero to six fragments, glued the way an unfinished line is: with a space, a newline or nothing. */
private fun joined(fragments: List<String>): Generator<String> {
  val drawn = Generator.listsOf(IntDistribution.uniform(0, 6), Generator.sampledFrom(fragments))
  return Generator.zipWith(drawn, Generator.sampledFrom(SEPARATORS)) { parts, separator ->
    parts.joinToString(separator)
  }
}

private val SEPARATORS = listOf("", " ", "\n", "\n\n", "  ")

private val PYTHON = listOf(
  "def", "class", "return", "if", "else", "None", "True", "match", "case", "lambda", "yield",
  "name", "x", "ü", "_", "上",
  " = ", " == ", ":", ",", "(", ")", "[", "]", "{", "}", "\\", "\\\n",
  "# comment", "# ü", "#", "@decorator", "    ", "\t",
  "42", "0x1f", "1_000", "3.14", "1e-3", "2j",
  "'text'", "\"text\"", "'''one\ntwo'''", "f\"{x}\"", "r\"\\\\d\"", "b'bytes'", "t\"{x}\"",
  "\"unterminated", "'''unterminated", "'\\''", "\"\\\"\"",
)

private val MARKDOWN = listOf(
  "# Heading", "## Sub", "###### Six", "Heading\n===", "Heading\n---",
  "*emphasis*", "**strong**", "~~struck~~", "`code`", "```python\nx = 1\n```", "```\n", "```",
  "[link](https://x.dev)", "![alt](a.png)", "> quote", "> # nested", "- item", "* item", "1. item",
  "---", "| a | b |\n|---|---|\n| 1 | 2 |", "<div>html</div>", "text", "ü", "", "|", ">", "-", "#",
  "\\*escaped\\*", "  indented code", "\n",
)

private val JSON = listOf(
  "\"key\"", ":", ",", "{", "}", "[", "]", "1", "-2", "3.5e+10", "true", "false", "null",
  "True", "nulll", "tru", "0x1",
  "\"unterminated", "\"esc\\\"aped\"", "\"\\\\\"", "\"ü\"", " ", "\n", "ü", "-", ".", "e",
)

private val SHELL = listOf(
  "echo", "ls", "if", "then", "fi", "for", "in", "do", "done", "cat",
  "'single'", "\"double\"", "`backtick`", "\"unterminated", "'unterminated", "`unterminated",
  "\$HOME", "\${NAME}", "\$1", "\$?", "\$#", "\$", "\${", "\$*",
  "# comment", "a#b", "#", "x=1", "my-tool", "--flag", "\\", "\\\"", "|", ";", "&&", "(", ")",
  "#!/bin/sh", "ü", " ", "\n", "\"a \$B c\"", "\"a \${B:-d} c\"",
)

private val IPYTHON = listOf(
  "%%bash\n", "%%sh\n", "%%markdown\n", "%%time\n", "%%python\n", "%%unknown\n", "%%!\n", "%%", "%",
  "%matplotlib inline", "%time x", "x = %ls", "y = 1", "# %notamagic", "'%ls'", "\"%time\"",
  "(", ")", "def f():", "    %pwd", "\\\n", "ü", " ", "\n", "x", "=", "% %", "echo hi",
)
