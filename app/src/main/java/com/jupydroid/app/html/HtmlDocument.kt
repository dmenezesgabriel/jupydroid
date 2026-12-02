package com.jupydroid.app.html

import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.RichInline
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node

/**
 * A `text/html` output into [RichBlock]s - the same model a markdown cell parses to, so the
 * same Compose renderer draws it and no WebView is involved.
 *
 * jsoup is used for the tree only; `Element.html()` and the whole serialising half of it are
 * never touched, exactly as `org.commonmark.renderer` is never touched on the markdown side.
 * Its lenient tree builder is the point: what a kernel sends is whatever some library chose
 * to emit, and it must degrade rather than throw.
 *
 * ```
 * HtmlDocument.parse("<h3>Results</h3>")  // [Heading(level = 3, …)]
 * ```
 */
object HtmlDocument {
  fun parse(html: String): List<RichBlock> = Jsoup.parseBodyFragment(html).body().blocks()

  /**
   * The image a single inline HTML tag is, or null when it is any other tag. A markdown parser hands
   * inline HTML over one tag at a time, so only a void tag stands alone; `<img>` is the one that
   * draws, Jewel's void-tag branch (intellij-community@406a27a8
   * platform/jewel/markdown/core/.../MarkdownHtmlInlinesConverter.kt) - ADR-0088.
   *
   * ```
   * HtmlDocument.inlineImage("<img src=\"a.png\">")  // Image(source = "a.png", …)
   * HtmlDocument.inlineImage("<b>")                  // null
   * ```
   */
  fun inlineImage(tag: String): RichInline.Image? =
    Jsoup.parseBodyFragment(tag).body().children().singleOrNull()?.takeIf { it.tagName() == "img" }?.asImage()

  /**
   * Children into blocks, with any run of loose inlines gathered into a paragraph of its own.
   * That is what a browser does with `<div>text<p>para</p></div>`, and the only way
   * `display(HTML("hello"))` draws at all.
   */
  private fun Element.blocks(): List<RichBlock> {
    val blocks = mutableListOf<RichBlock>()
    val loose = mutableListOf<RichInline>()
    val children = childNodes().filterNot { it.isIgnored() }
    children.forEach { node ->
      val nested = node.asBlocks()
      if (nested == null) {
        loose += node.asInlines()
        return@forEach
      }
      blocks += loose.takeParagraph()
      blocks += nested
    }
    return blocks + loose.takeParagraph()
  }

  /** Null means "this is inline"; an empty list means a container that held nothing. */
  private fun Node.asBlocks(): List<RichBlock>? {
    val element = this as? Element ?: return null
    val build = BLOCK_BUILDERS[element.tagName()]
    return build?.invoke(element)
  }

  private fun Element.items(): List<List<RichBlock>> = children().filter { it.tagName() == "li" }.map { it.blocks() }

  private fun Element.startFrom(): Int = attr("start").toIntOrNull() ?: 1

  /** Drains a run of loose inlines into a paragraph, or into nothing if it was only spacing. */
  private fun MutableList<RichInline>.takeParagraph(): List<RichBlock> {
    val run = trimEdges()
    clear()
    val paragraph = listOf(RichBlock.Paragraph(run)).takeIf { run.isNotEmpty() }
    return paragraph.orEmpty()
  }

  private val CONTAINER_TAGS =
    setOf("div", "span", "section", "article", "figure", "figcaption", "main", "center", "details")

  /**
   * One builder per tag that becomes a block. A container has no shape of its own, so its own
   * builder flattens its children into the document.
   */
  private val BLOCK_BUILDERS: Map<String, (Element) -> List<RichBlock>> = buildMap {
    for (level in 1..6) {
      this["h$level"] = { element -> listOf(RichBlock.Heading(level, element.childInlines())) }
    }
    this["p"] = { element -> listOf(RichBlock.Paragraph(element.childInlines())) }
    this["pre"] = { element -> listOf(RichBlock.CodeBlock(element.wholeText().trim('\n'), language = null)) }
    this["blockquote"] = { element -> listOf(RichBlock.BlockQuote(element.blocks())) }
    this["ul"] = { element -> listOf(RichBlock.ListBlock(ordered = false, startFrom = 1, items = element.items())) }
    this["ol"] = { element ->
      listOf(RichBlock.ListBlock(ordered = true, startFrom = element.startFrom(), items = element.items()))
    }
    this["hr"] = { _ -> listOf(RichBlock.ThematicBreak) }
    this["table"] = { element -> element.asTable() }
    CONTAINER_TAGS.forEach { tag -> this[tag] = { element -> element.blocks() } }
  }
}
