package com.jupydroid.app.markdown

import com.jupydroid.app.property.PropertyRuns
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.RichInline
import com.jupydroid.app.richtext.plainText
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The heading a number goes on, over the documents a cell can hold rather than the one example the
 * repair carried (ADR-0211).
 *
 * `toc:display-numbering`'s *"Show heading number in the document"* puts the prefix into the
 * rendered heading itself, so the rule a person is shown is: exactly one heading gains the number,
 * and it is the lowest-numbered one at the top of the cell - the one the table of contents has an
 * entry for - with the first written winning a tie.
 *
 * The oracle is written here from that sentence (the lowest level, the first of it) rather than
 * calling [MarkdownDocument.heading], so a change to the picking rule cannot move the test with it;
 * the second property is what checks that the rule the panel reads is the same one.
 */
class HeadingNumberingPropertyTest {
  @Test
  fun theNumberGoesOnExactlyTheHeadingTheRuleNames() {
    PropertyRuns.forAll(documents()) { drawn -> assertNumbered(drawn) }
  }

  /** The panel's own answer is the same heading: a number in the list that is not in the cell lies. */
  @Test
  fun theHeadingThePanelNamesIsTheOneTheNumberGoesOn() {
    PropertyRuns.forAll(documents()) { drawn -> assertPanelNamesTheSame(drawn) }
  }

  private fun assertNumbered(drawn: DrawnDocument) {
    val blocks = MarkdownDocument.parse(drawn.source)
    val prefix = drawn.prefix
    val candidate = winningIndex(blocks)
    val winning = candidate.takeIf { prefix.isNotEmpty() }
    val numbered = blocks.withHeadingNumbered(prefix)
    assertEquals("'${drawn.source}'", blocks.size, numbered.size)
    if (winning == null) {
      assertEquals("'${drawn.source}' numbered by '$prefix'", blocks, numbered)
      return
    }
    blocks.forEachIndexed { at, block ->
      assertOnlyTheWinningHeadingChanges(drawn, block, numbered[at], at == winning)
    }
  }

  private fun assertPanelNamesTheSame(drawn: DrawnDocument) {
    val blocks = MarkdownDocument.parse(drawn.source)
    val winning = winningIndex(blocks)
    val found = MarkdownDocument.heading(blocks)
    if (winning == null) {
      assertNull("'${drawn.source}' has no heading of its own", found)
      return
    }
    val pictured = blocks[winning] as RichBlock.Heading
    assertEquals("'${drawn.source}'", pictured.level, found?.level)
    assertEquals("'${drawn.source}'", winning, blocks.indexOfFirst { it === found })
  }

  /** The winning heading gains the prefix; every other block is the block that came in. */
  private fun assertOnlyTheWinningHeadingChanges(
    drawn: DrawnDocument,
    before: RichBlock,
    after: RichBlock,
    winning: Boolean,
  ) {
    if (!winning) {
      assertEquals("'${drawn.source}' changed a block that is not the heading", before, after)
      return
    }
    assertWinningHeading(drawn, before, after)
  }

  private fun assertWinningHeading(drawn: DrawnDocument, before: RichBlock, after: RichBlock) {
    val heading = requireNotNull(before as? RichBlock.Heading) {
      "'${drawn.source}' numbered a block that is no heading"
    }
    val numbered = requireNotNull(after as? RichBlock.Heading) { "'${drawn.source}' lost a heading" }
    val prefix = drawn.prefix
    assertEquals("'${drawn.source}'", heading.level, numbered.level)
    val inlines = heading.inlines
    assertEquals("'${drawn.source}'", listOf<RichInline>(RichInline.Text(prefix)) + inlines, numbered.inlines)
    assertEquals("'${drawn.source}'", prefix + readText(inlines), readText(numbered.inlines))
  }

  private fun readText(inlines: List<RichInline>): String = inlines.plainText()

  /** The lowest level among the top-level headings, the first of it; null when there is none. */
  private fun winningIndex(blocks: List<RichBlock>): Int? {
    val headings = blocks.mapIndexedNotNull { at, block -> levelAt(at, block) }
    val lowest = headings.minOfOrNull { it.second } ?: return null
    val winning = headings.first { it.second == lowest }
    return winning.first
  }

  private fun levelAt(at: Int, block: RichBlock): Pair<Int, Int>? {
    val heading = block as? RichBlock.Heading ?: return null
    return at to heading.level
  }
}

/** One document to write, and the prefix a heading would be numbered with. */
private class DrawnDocument(val source: String, val prefix: String)

private fun documents(): Generator<DrawnDocument> {
  val blocks = Generator.listsOf(IntDistribution.uniform(0, 4), Generator.sampledFrom(DOCUMENT_BLOCKS))
  return Generator.zipWith(blocks, Generator.sampledFrom(PREFIXES)) { drawn, prefix ->
    DrawnDocument(drawn.joinToString("\n\n"), prefix)
  }
}

/**
 * Every shape a cell's top level can hold. The nested heading is here on purpose: a heading inside
 * a quote is not the cell's, so it is never the one a number goes on.
 */
private val DOCUMENT_BLOCKS = listOf(
  "# One", "## Two", "### Three", "###### Six", "Setext\n===", "Setext\n---",
  "prose", "more prose", "- item", "1. first", "> quote", "> # Nested heading",
  "```\ncode\n```", "---", "| a |\n|---|\n| 1 |",
)

private val PREFIXES = listOf("", "1. ", "2.3. ", "A) ", "  ", "ü", "10.", "1.2.3.4. ")
