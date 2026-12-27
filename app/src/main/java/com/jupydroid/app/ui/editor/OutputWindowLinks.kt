package com.jupydroid.app.ui.editor

import com.jupydroid.app.richtext.PlainTextLink
import com.jupydroid.app.richtext.plainTextLinks

/**
 * The links a text output draws: the whole text's when nothing is cut, or only the two visible
 * slices' when [window] hides a middle. Offsets in the tail shift back into the full text; a
 * hidden line is never drawn, so its links are not looked for. Scanning a runaway print's whole
 * text with the URL regex on every streamed chunk was the per-frame cost this avoids.
 */
internal fun linksInWindow(text: String, withPaths: Boolean, window: OutputLineWindow?): List<PlainTextLink> {
  if (window == null) return text.plainTextLinks(withPaths = withPaths)
  val headText = text.take(window.headEnd)
  val tailText = text.substring(window.tailStart)
  val head = headText.plainTextLinks(withPaths = withPaths)
  val tailLinks = tailText.plainTextLinks(withPaths = withPaths)
  val tail = mutableListOf<PlainTextLink>()
  for (link in tailLinks) {
    val start = link.start + window.tailStart
    val end = link.end + window.tailStart
    tail += link.copy(start = start, end = end)
  }
  return head + tail
}
