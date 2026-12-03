package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OutputLineWindowTest {
  private fun lines(count: Int, trailingNewline: Boolean = true): String {
    val postfix = when (trailingNewline) {
      true -> "\n"
      false -> ""
    }
    return (0 until count).joinToString("\n", postfix = postfix) { "line $it" }
  }

  @Test
  fun aTextWithinTheLimitIsDrawnWhole() {
    assertNull(outputLineWindowOf(lines(OUTPUT_LINE_LIMIT)))
    assertNull(outputLineWindowOf(lines(OUTPUT_LINE_LIMIT, trailingNewline = false)))
    assertNull(outputLineWindowOf(""))
  }

  /** A print ends in a line feed, which ends the last line rather than opening one more. */
  @Test
  fun aTrailingLineFeedIsNotALine() {
    assertNull(outputLineWindowOf(lines(OUTPUT_LINE_LIMIT)))
    assertEquals(1, outputLineWindowOf(lines(OUTPUT_LINE_LIMIT) + "one more")?.hiddenLines)
  }

  /** One line can be as long as it likes: the window counts lines, as VS Code's does. */
  @Test
  fun oneLongLineIsNotCut() {
    assertNull(outputLineWindowOf("x".repeat(1_000_000)))
  }

  @Test
  fun aLongTextKeepsItsHeadAndItsTail() {
    val text = lines(1000)
    val window = outputLineWindowOf(text)!!

    val head = text.substring(0, window.headEnd)
    val tail = text.substring(window.tailStart)
    assertEquals((0 until 25).joinToString("\n") { "line $it" }, head)
    assertEquals((995 until 1000).joinToString("\n", postfix = "\n") { "line $it" }, tail)
    assertEquals(970, window.hiddenLines)
  }

  /** Head, hidden and tail account for every line, so nothing is lost and nothing drawn twice. */
  @Test
  fun theHiddenLinesAreExactlyThoseBetweenHeadAndTail() {
    val text = lines(OUTPUT_LINE_LIMIT + 7, trailingNewline = false)
    val window = outputLineWindowOf(text)!!

    val hidden = text.substring(window.headEnd + 1, window.tailStart - 1).split("\n")
    assertEquals(window.hiddenLines, hidden.size)
    assertEquals("line 25", hidden.first())
    assertEquals("line 31", hidden.last())
  }

  /** A search hit is hidden when any of it falls between head and tail, so one cut in half counts too. */
  @Test
  fun aRangeIsHiddenWhenAnyOfItFallsBetweenHeadAndTail() {
    val text = lines(1000)
    val window = outputLineWindowOf(text)!!

    assertTrue(window.hides(text.rangeOf("line 500")))
    assertTrue(window.hides(window.headEnd - 2..window.headEnd + 2))
    assertTrue(window.hides(window.tailStart - 2..window.tailStart + 2))
    assertFalse(window.hides(text.rangeOf("line 3\n")))
    assertFalse(window.hides(text.rangeOf("line 999")))
  }

  @Test
  fun aScrolledTextWithinItsLimitIsDrawnWhole() {
    assertNull(outputTailWindowOf(lines(SCROLLED_OUTPUT_LINE_LIMIT)))
    assertNull(outputTailWindowOf(""))
  }

  /** A scrolled box keeps only its last lines, as VS Code's `scrollableArrayOfString` does: no head at all. */
  @Test
  fun aLongScrolledTextKeepsOnlyItsTail() {
    val text = lines(1000)
    val window = outputTailWindowOf(text, limit = 100)!!

    assertEquals(0, window.headEnd)
    assertEquals((900 until 1000).joinToString("\n", postfix = "\n") { "line $it" }, text.substring(window.tailStart))
    assertEquals(900, window.hiddenLines)
  }

  /** A print's final line feed is not a line here either, so the tail spends no row on it. */
  @Test
  fun aTrailingLineFeedIsNotALineOfTheTail() {
    assertNull(outputTailWindowOf(lines(100), limit = 100))
    val window = outputTailWindowOf(lines(100, trailingNewline = false) + "\none more", limit = 100)!!
    assertEquals(1, window.hiddenLines)
  }

  @Test
  fun aScrolledTextHidesEverythingAboveItsTail() {
    val text = lines(1000)
    val window = outputTailWindowOf(text, limit = 100)!!

    assertTrue(window.hides(text.rangeOf("line 0\n")))
    assertTrue(window.hides(window.tailStart - 2..window.tailStart + 2))
    assertFalse(window.hides(text.rangeOf("line 900")))
  }

  private fun String.rangeOf(needle: String): IntRange = indexOf(needle).let { it until it + needle.length }

  @Test
  fun aTextWithinOneChunkIsOneChunk() {
    val text = lines(OUTPUT_CHUNK_LINES)
    assertEquals(listOf(text.indices), outputTextChunksOf(text))
    assertEquals(listOf("".indices), outputTextChunksOf(""))
  }

  @Test
  fun aLongTextIsSplitEveryChunkOfLines() {
    val chunks = outputTextChunksOf(lines(2500), linesPerChunk = 1000)
    val text = lines(2500)

    assertEquals(listOf(1000, 1000, 500), chunks.map { text.substring(it).trimEnd('\n').split("\n").size })
    assertEquals("line 1000", text.substring(chunks[1]).substringBefore("\n"))
  }

  /** A final line feed ends the last chunk's last line; it does not open an empty chunk after it. */
  @Test
  fun aTrailingLineFeedOpensNoChunk() {
    assertEquals(2, outputTextChunksOf(lines(2000), linesPerChunk = 1000).size)
  }

  /** Stacked one per chunk, the line feeds between them are the seams - nothing lost, nothing doubled. */
  @Test
  fun theChunksJoinedByLineFeedsAreTheText() {
    for (text in listOf(lines(2500), lines(2500, trailingNewline = false), lines(2000))) {
      val chunks = outputTextChunksOf(text, linesPerChunk = 1000)
      assertEquals(text, chunks.joinToString("\n") { text.substring(it) })
    }
  }

  /** The cells row's own sentence (`hiddenCellsLabel`), counting lines instead. */
  @Test
  fun theHiddenCountReadsAsASentence() {
    assertEquals("1 line hidden", hiddenLinesLabel(1))
    assertEquals("970 lines hidden", hiddenLinesLabel(970))
  }
}
