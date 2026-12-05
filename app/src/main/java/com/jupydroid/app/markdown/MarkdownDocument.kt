package com.jupydroid.app.markdown

import com.jupydroid.app.html.HtmlDocument
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.RichInline
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TableBlock
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlBlock
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.Parser
import kotlin.reflect.KClass

/**
 * Markdown source into [RichBlock]s, using commonmark-java's AST.
 *
 * The AST is walked directly by sibling chain rather than with a `Visitor`: the model is a tree
 * of immutable lists, so building it bottom-up reads better than accumulating into a visitor's
 * mutable state. `org.commonmark.renderer` is never touched - nothing here produces HTML, which
 * is the whole point of drawing markdown in Compose instead of a WebView.
 *
 * ```
 * MarkdownDocument.parse("## Results")  // [Heading(level = 2, …)]
 * ```
 */
object MarkdownDocument {
  // StrikethroughExtension's default strikes one tilde as well as two, as marked@17.0.6's `gfm.del`
  // rule, `^(~~?)(?=[^\s~])…\1`, does. AutolinkExtension's default links a scheme URL, a `www.` host
  // and an email, the three marked@17.0.6's gfm `url` rule links.
  private val parser: Parser =
    Parser
      .builder()
      .extensions(listOf(TablesExtension.create(), StrikethroughExtension.create(), AutolinkExtension.create()))
      .build()

  fun parse(source: String): List<RichBlock> = parser.parse(source).blocks()

  /**
   * The heading this source is, or null when it holds no heading of its own.
   *
   * **The lowest number wins**, which is `MarkdownCell.headingInfo` read literally -
   * `headings.reduce((prev, curr) => prev.level <= curr.level ? prev : curr)`
   * (`packages/cells/src/widget.ts:2213-2226`) - so a cell opening on `###` and going on to `#`
   * heads an H1 section rather than an H3 one, and a tie keeps the first occurrence (`<=`).
   *
   * **Parsed, never pattern-matched.** JupyterLab renders the source and reads back `<h1>`-`<h6>`
   * (`packages/toc/src/utils/markdown.ts:78-114`), so a `#` inside a fence is not a heading and a
   * setext underline is one. **Top level only**, because `getHeadingTokens` looks at the type of
   * each token `_marked.lexer` returns and never descends
   * (`packages/markedparser-extension/src/index.ts:268-298`): a heading inside a blockquote or a
   * list item is not the cell's heading.
   *
   * Exposed as the whole block, not only its level, because the table of contents needs the
   * winning heading's text too - one reduce, read by both [headingLevel] and the ToC builder,
   * rather than the tie rule implemented twice.
   *
   * ```
   * MarkdownDocument.heading("## Results")  // Heading(level = 2, "Results")
   * ```
   */
  fun heading(source: String): RichBlock.Heading? = heading(parse(source))

  /**
   * The same reduce over blocks that were parsed already, so a caller that has them does not parse
   * twice - which is what [withHeadingNumbered] needs to put a number on the *same* heading this
   * picked.
   */
  fun heading(blocks: List<RichBlock>): RichBlock.Heading? {
    val headings = blocks.filterIsInstance<RichBlock.Heading>()
    return headings.reduceOrNull { lowest, next ->
      lowest.takeIf { lowest.level <= next.level } ?: next
    }
  }

  /**
   * The heading level this source is, or null when it holds no heading of its own.
   *
   * ```
   * MarkdownDocument.headingLevel("## Results")  // 2
   * ```
   */
  fun headingLevel(source: String): Int? = heading(source)?.level

  /**
   * An HTML block reads as an HTML output does, through [HtmlDocument], whose subset parse is the
   * sanitizer: JupyterLab's marked and VS Code's `MarkdownIt({ html: true })` both draw it (ADR-0088).
   */
  private fun Node.blocks(): List<RichBlock> = children().flatMap { child ->
    (child as? HtmlBlock)?.let { HtmlDocument.parse(it.literal) } ?: listOfNotNull(child.asBlock())
  }

  private fun Node.asBlock(): RichBlock? = BLOCK_BUILDERS[this::class]?.invoke(this)

  /** One builder per node type; a type with no row is dropped rather than shown as its own markup. */
  private val BLOCK_BUILDERS: Map<KClass<out Node>, (Node) -> RichBlock> = mapOf(
    Heading::class to { node -> RichBlock.Heading((node as Heading).level, node.inlines()) },
    Paragraph::class to { node -> RichBlock.Paragraph(node.inlines()) },
    FencedCodeBlock::class to { node ->
      val code = node as FencedCodeBlock
      val info = code.info
      RichBlock.CodeBlock(code.literal, info?.takeIf { text -> text.isNotBlank() })
    },
    IndentedCodeBlock::class to { node -> RichBlock.CodeBlock((node as IndentedCodeBlock).literal, null) },
    BlockQuote::class to { node -> RichBlock.BlockQuote((node as BlockQuote).blocks()) },
    BulletList::class to { node ->
      val list = node as BulletList
      RichBlock.ListBlock(ordered = false, startFrom = 1, items = list.items())
    },
    OrderedList::class to { node ->
      val list = node as OrderedList
      RichBlock.ListBlock(ordered = true, startFrom = list.markerStartNumber ?: 1, items = list.items())
    },
    ThematicBreak::class to { _ -> RichBlock.ThematicBreak },
    TableBlock::class to { node -> (node as TableBlock).asTable { block -> block.inlines() } },
  )

  /** Each item is its own block list: an item may hold a paragraph and then a nested list. */
  private fun Node.items(): List<List<RichBlock>> = children().filterIsInstance<ListItem>().map { it.blocks() }

  private fun Node.inlines(): List<RichInline> = children().mapNotNull { it.asInline() }

  private fun Node.asInline(): RichInline? = INLINE_BUILDERS[this::class]?.invoke(this)

  /** One builder per inline type; an unmatched node - a link definition - has no place in a cell. */
  private val INLINE_BUILDERS: Map<KClass<out Node>, (Node) -> RichInline?> = mapOf(
    Text::class to { node -> RichInline.Text((node as Text).literal) },
    Code::class to { node -> RichInline.Code((node as Code).literal) },
    Emphasis::class to { node -> RichInline.Emphasis((node as Emphasis).inlines()) },
    StrongEmphasis::class to { node -> RichInline.StrongEmphasis((node as StrongEmphasis).inlines()) },
    Strikethrough::class to { node -> RichInline.Strikethrough((node as Strikethrough).inlines()) },
    Link::class to { node -> RichInline.Link((node as Link).destination, node.inlines()) },
    Image::class to { node -> RichInline.Image((node as Image).destination, node.inlines()) },
    SoftLineBreak::class to { _ -> RichInline.SoftLineBreak },
    HardLineBreak::class to { _ -> RichInline.HardLineBreak },
    // One tag at a time: an `<img>` draws, and a paired tag's halves drop around the text between them.
    HtmlInline::class to { node -> HtmlDocument.inlineImage((node as HtmlInline).literal) },
  )
}
