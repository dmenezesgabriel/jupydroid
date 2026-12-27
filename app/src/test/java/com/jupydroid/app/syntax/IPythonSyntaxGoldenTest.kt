package com.jupydroid.app.syntax

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The spans IPython highlighting paints for the tricky shapes a cell can contain, pinned
 * byte for byte as origin/main produced them before the line-magic mask became a sorted-span
 * lookup. Any change to a span's bounds or kind here changes what the editor colours.
 */
class IPythonSyntaxGoldenTest {
  @Test
  fun trickySourcesHighlightExactlyAsOriginMainDid() {
    val syntax = IPythonSyntax()
    GOLDEN.forEach { case ->
      assertEquals(case.name, case.expected, syntax.spansOf(case.source))
    }
  }

  private data class GoldenCase(val name: String, val source: String, val expected: List<SyntaxSpan>)

  private companion object {
    val GOLDEN = listOf(
      GoldenCase(
        "emptyCell",
        "",
        emptyList(),
      ),
      GoldenCase(
        "nestedQuotes",
        "s = \"it's \\\"quoted\\\"\"\nt = 'a \" b'\n# it's \"quoted\"" +
          "\n",
        listOf(
          span(4, 21, SyntaxKind.STRING),
          span(26, 33, SyntaxKind.STRING),
          span(34, 49, SyntaxKind.COMMENT),
        ),
      ),
      GoldenCase(
        "nestedTriple",
        "s = \"\"\"outer 'single' \\\"double\\\" %ls\"\"\"\nt = '''in" +
          "ner \"q\"\n%time x = 1'''\n",
        listOf(
          span(4, 39, SyntaxKind.STRING),
          span(44, 71, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "unterminatedStrings",
        "x = \"unterminated\ny = 'also\n%ls\n",
        listOf(
          span(28, 29, SyntaxKind.MAGIC),
          span(29, 31, SyntaxKind.KEYWORD),
        ),
      ),
      GoldenCase(
        "unterminatedTriple",
        "s = \"\"\"docs\n%ls\nstill inside\n",
        listOf(
          span(4, 6, SyntaxKind.STRING),
          span(12, 13, SyntaxKind.MAGIC),
          span(13, 15, SyntaxKind.KEYWORD),
        ),
      ),
      GoldenCase(
        "tripleQuotes",
        "s = '''line1\n%time x = 1\nline3'''\n%%bash\necho hi\n",
        listOf(
          span(4, 33, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "fStringWithBraces",
        "name = \"world\"\nx = f\"hello {name}, %s {1 + 2}\"\ny = f'{" +
          "name!r:>10}'\nz = f\"{'nested'}\"\nw = f\"{{literal}} %ls\"" +
          "\n",
        listOf(
          span(7, 14, SyntaxKind.STRING),
          span(19, 21, SyntaxKind.STRING),
          span(21, 27, SyntaxKind.STRING),
          span(33, 38, SyntaxKind.STRING),
          span(39, 40, SyntaxKind.NUMBER),
          span(43, 44, SyntaxKind.NUMBER),
          span(45, 46, SyntaxKind.STRING),
          span(51, 53, SyntaxKind.STRING),
          span(61, 64, SyntaxKind.STRING),
          span(65, 66, SyntaxKind.STRING),
          span(71, 73, SyntaxKind.STRING),
          span(74, 82, SyntaxKind.STRING),
          span(83, 84, SyntaxKind.STRING),
          span(89, 91, SyntaxKind.STRING),
          span(91, 92, SyntaxKind.STRING),
          span(93, 101, SyntaxKind.STRING),
          span(102, 106, SyntaxKind.STRING),
          span(106, 107, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "commentWithQuotes",
        "# don't \"do\" this %ls\nx = 1  # trailing 'quote' %time\n",
        listOf(
          span(0, 21, SyntaxKind.COMMENT),
          span(26, 27, SyntaxKind.NUMBER),
          span(29, 53, SyntaxKind.COMMENT),
        ),
      ),
      GoldenCase(
        "magics",
        "%matplotlib inline\n%time x = 1\nx = %ls\n%pip install \"six" +
          "\"\n  %ls\n",
        listOf(
          span(0, 1, SyntaxKind.MAGIC),
          span(1, 11, SyntaxKind.KEYWORD),
          span(19, 20, SyntaxKind.MAGIC),
          span(20, 24, SyntaxKind.KEYWORD),
          span(35, 36, SyntaxKind.MAGIC),
          span(36, 38, SyntaxKind.KEYWORD),
          span(39, 40, SyntaxKind.MAGIC),
          span(40, 43, SyntaxKind.KEYWORD),
          span(60, 61, SyntaxKind.MAGIC),
          span(61, 63, SyntaxKind.KEYWORD),
        ),
      ),
      GoldenCase(
        "shellEscape",
        "!ls -la\nfiles = !ls \"my dir\"\nprint(files)\n",
        listOf(
          span(20, 28, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "cellMagicBash",
        "%%bash\necho \"hi %s\"\n# comment\n",
        listOf(
          span(0, 2, SyntaxKind.MAGIC),
          span(2, 6, SyntaxKind.KEYWORD),
          span(7, 11, SyntaxKind.FUNCTION),
          span(12, 19, SyntaxKind.STRING),
          span(20, 29, SyntaxKind.COMMENT),
        ),
      ),
      GoldenCase(
        "cellMagicMarkdown",
        "%%markdown\n# Heading\n- item with `%%ls`\n",
        listOf(
          span(0, 2, SyntaxKind.MAGIC),
          span(2, 10, SyntaxKind.KEYWORD),
          span(11, 20, SyntaxKind.HEADING),
          span(21, 22, SyntaxKind.MARKER),
          span(33, 39, SyntaxKind.CODE),
        ),
      ),
      GoldenCase(
        "cellMagicUnknown",
        "%%ruby\nputs '%ls'\n",
        listOf(
          span(0, 2, SyntaxKind.MAGIC),
          span(2, 6, SyntaxKind.KEYWORD),
        ),
      ),
      GoldenCase(
        "cellMagicBang",
        "%%!\nls '%ls'\n",
        listOf(
          span(0, 2, SyntaxKind.MAGIC),
          span(2, 3, SyntaxKind.KEYWORD),
          span(4, 6, SyntaxKind.FUNCTION),
          span(7, 12, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "unicode",
        "变量 = \"你好，世界 %ls\"\n# ünïcödé 'quoted' %time\nπ = 3.14\n",
        listOf(
          span(5, 16, SyntaxKind.STRING),
          span(17, 41, SyntaxKind.COMMENT),
          span(46, 50, SyntaxKind.NUMBER),
        ),
      ),
      GoldenCase(
        "crlf",
        "x = 1\r\n%ls\r\ny = \"a % b\"\r\n# %notamagic\r\n%%bash\r\ne" +
          "cho hi\r\n",
        listOf(
          span(4, 5, SyntaxKind.NUMBER),
          span(7, 8, SyntaxKind.MAGIC),
          span(8, 10, SyntaxKind.KEYWORD),
          span(16, 23, SyntaxKind.STRING),
          span(25, 37, SyntaxKind.COMMENT),
        ),
      ),
      GoldenCase(
        "loneSigils",
        "%\n%%\n%mat\nx = %\na = % b\n",
        listOf(
          span(0, 1, SyntaxKind.MAGIC),
          span(5, 6, SyntaxKind.MAGIC),
          span(6, 9, SyntaxKind.KEYWORD),
          span(14, 15, SyntaxKind.MAGIC),
          span(20, 21, SyntaxKind.MAGIC),
        ),
      ),
      GoldenCase(
        "magicInsideParens",
        "f(x = %ls)\nx = (\n%ls\n)\n",
        emptyList(),
      ),
      GoldenCase(
        "finishedString",
        "s = \"first line %ls\"\nx = 1\n",
        listOf(
          span(4, 20, SyntaxKind.STRING),
          span(25, 26, SyntaxKind.NUMBER),
        ),
      ),
      GoldenCase(
        "editedMidString",
        "s = \"first line\nsecond line %ls\n",
        emptyList(),
      ),
      GoldenCase(
        "editedMidTripleString",
        "s = \"\"\"first\nsecond %ls\nthird",
        listOf(
          span(4, 6, SyntaxKind.STRING),
        ),
      ),
      GoldenCase(
        "editedCutInsideMagicArgs",
        "%pip install \"six\nx = 1",
        listOf(
          span(0, 1, SyntaxKind.MAGIC),
          span(1, 4, SyntaxKind.KEYWORD),
          span(22, 23, SyntaxKind.NUMBER),
        ),
      ),
    )

    private fun span(start: Int, end: Int, kind: SyntaxKind): SyntaxSpan = SyntaxSpan(start, end, kind)
  }
}
