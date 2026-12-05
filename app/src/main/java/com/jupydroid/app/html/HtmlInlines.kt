package com.jupydroid.app.html

import com.jupydroid.app.richtext.RichInline
import org.jsoup.nodes.Comment
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * The inline half of [HtmlDocument]: what goes *inside* a block, and the whitespace rules that
 * decide where one starts and ends.
 *
 * Separate from the block walk because it is a separate question - the block walk asks what
 * shape the document has, this asks what the text looks like - and because both halves need
 * [isIgnored], which neither should be able to forget.
 */
internal fun Element.childInlines(): List<RichInline> =
  childNodes().filterNot { it.isIgnored() }.flatMap { it.asInlines() }.trimEdges()

internal fun Node.asInlines(): List<RichInline> {
  val text = (this as? TextNode)?.let { textInlines(it) }
  val marked = (this as? Element)?.let { it.markedInlines() }
  return text ?: marked.orEmpty()
}

/** A text node's own run, or nothing when it is only spacing. */
private fun textInlines(node: TextNode): List<RichInline> {
  val text = node.text()
  val nonEmpty = text.takeIf { it.isNotEmpty() }
  return listOfNotNull(nonEmpty?.let(RichInline::Text))
}

private fun Element.markedInlines(): List<RichInline> {
  val build = TAG_INLINES[tagName()]
  return build?.invoke(this) ?: childInlines()
}

/** One builder per recognised tag; anything else contributes its content and no mark of its own. */
private val TAG_INLINES: Map<String, (Element) -> List<RichInline>> = mapOf(
  "b" to { element -> listOf(RichInline.StrongEmphasis(element.childInlines())) },
  "strong" to { element -> listOf(RichInline.StrongEmphasis(element.childInlines())) },
  "i" to { element -> listOf(RichInline.Emphasis(element.childInlines())) },
  "em" to { element -> listOf(RichInline.Emphasis(element.childInlines())) },
  "cite" to { element -> listOf(RichInline.Emphasis(element.childInlines())) },
  "var" to { element -> listOf(RichInline.Emphasis(element.childInlines())) },
  "code" to { element -> listOf(RichInline.Code(element.wholeText())) },
  "kbd" to { element -> listOf(RichInline.Code(element.wholeText())) },
  "samp" to { element -> listOf(RichInline.Code(element.wholeText())) },
  "tt" to { element -> listOf(RichInline.Code(element.wholeText())) },
  "a" to { element -> listOf(RichInline.Link(element.attr("href"), element.childInlines())) },
  "br" to { _ -> listOf(RichInline.HardLineBreak) },
  "img" to { element -> listOf(element.asImage()) },
)

/**
 * An `<img>` as the image a markdown `![]()` is, its `src` carried as written for the resolver where
 * it draws (jupyterlab@7f0e690 packages/rendermime/src/renderers.ts, `handleAttr`).
 *
 * ```
 * Jsoup.parseBodyFragment("<img src=\"a.png\" width=\"120\">").selectFirst("img")!!.asImage() // width 120
 * ```
 */
internal fun Element.asImage(): RichInline.Image = RichInline.Image(
  source = attr("src"),
  alt = listOfNotNull(attr("alt").takeIf { it.isNotEmpty() }?.let(RichInline::Text)),
  width = attr("width").cssPixels(),
)

/**
 * Jewel's rule for an `<img>` dimension: leading digits with no unit or `px` are pixels, and any other
 * unit is no width at all, so the picture draws at its own
 * (intellij-community@406a27a8 platform/jewel/markdown/core/.../DimensionSize.kt, `parseDimensionSize`).
 */
private fun String.cssPixels(): Int? {
  val digits = trim().takeWhile(Char::isDigit)
  val unit = trim().removePrefix(digits).trim().trimEnd(';').lowercase()
  return digits.toIntOrNull()?.takeIf { unit == "" || unit == "px" }
}

/**
 * `<style>` and `<script>` hold text that is not content: pandas wraps every DataFrame in a
 * `<style scoped>` block, and a walk that treats unknown elements as text puts its CSS on screen.
 */
internal fun Node.isIgnored(): Boolean = this is Comment || (this is Element && tagName() in IGNORED_TAGS)

/**
 * HTML collapses runs of whitespace and drops it at a block's edges, so `<p>\n  hi\n</p>`
 * reads `hi`. jsoup's `TextNode.text()` does the collapsing; the edges are ours - and without
 * them the indentation between two tags becomes a paragraph of one space.
 */
internal fun List<RichInline>.trimEdges(): List<RichInline> {
  val kept = dropWhile { it.isBlankText() }.dropLastWhile { it.isBlankText() }.toMutableList()
  if (kept.isEmpty()) return emptyList()
  kept[0] = kept.first().mapText(String::trimStart)
  kept[kept.lastIndex] = kept.last().mapText(String::trimEnd)
  return kept
}

private fun RichInline.isBlankText(): Boolean = this is RichInline.Text && text.isBlank()

private fun RichInline.mapText(transform: (String) -> String): RichInline =
  (this as? RichInline.Text)?.let { RichInline.Text(transform(it.text)) } ?: this

private val IGNORED_TAGS = setOf("style", "script", "head", "title", "meta", "link")
