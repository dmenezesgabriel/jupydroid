package com.jupydroid.app.ui.editor

import com.jupydroid.app.richtext.plainTextLinks
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which links a windowed output looks for: only the head and tail it draws, with the tail's
 * offsets shifted back into the whole text. Scanning a runaway print's hidden middle with the URL
 * regex on every streamed chunk was the cost this removes.
 */
class OutputWindowLinksTest {
  private fun linesWith(links: Map<Int, String>, count: Int = 1000): String =
    (0 until count).joinToString("\n") { at -> links[at]?.let { "line $at $it" } ?: "line $at" }

  @Test
  fun linksInWindow_matchesTheWholeTextWhenNothingIsCut() {
    val text = "see https://a.io and https://b.io now"

    assertEquals(text.plainTextLinks(withPaths = false), linksInWindow(text, withPaths = false, window = null))
  }

  @Test
  fun linksInWindow_keepsHeadAndTailLinksAndDropsTheHiddenMiddle() {
    val text = linesWith(
      mapOf(0 to "https://head.io", 500 to "https://hidden.io", 999 to "https://tail.io"),
    )
    val window = outputLineWindowOf(text)!!

    val links = linksInWindow(text, withPaths = false, window = window)

    assertEquals(listOf("https://head.io", "https://tail.io"), links.map { it.destination })
    assertEquals(listOf("https://head.io", "https://tail.io"), links.map { text.substring(it.start, it.end) })
  }

  @Test
  fun linksInWindow_shiftsATailLinkBackIntoTheWholeText() {
    val text = linesWith(mapOf(999 to "https://tail.io"))
    val window = outputLineWindowOf(text)!!

    val link = linksInWindow(text, withPaths = false, window = window).single()
    val tail = text.substring(window.tailStart)
    val inTail = tail.indexOf("https://tail.io")

    assertEquals("https://tail.io", text.substring(link.start, link.end))
    assertEquals(window.tailStart + inTail, link.start)
  }

  @Test
  fun linksInWindow_withPathsKeepsATailWorkspacePath() {
    val text = linesWith(mapOf(999 to "File ~/mod.py:1, in f()"))
    val window = outputLineWindowOf(text)!!

    val link = linksInWindow(text, withPaths = true, window = window).single()

    assertEquals("/home/jupydroid/mod.py", link.destination)
    assertEquals("~/mod.py:1", text.substring(link.start, link.end))
  }

  @Test
  fun linksInWindow_aScrolledTailWithNoHeadStillFindsItsLinks() {
    val text = linesWith(mapOf(9999 to "https://tail.io"), count = 10_000)
    val window = outputTailWindowOf(text, limit = 100)!!
    val links = linksInWindow(text, withPaths = false, window = window)
    val link = links.single()

    assertEquals(0, window.headEnd)
    assertEquals("https://tail.io", text.substring(link.start, link.end))
  }
}
