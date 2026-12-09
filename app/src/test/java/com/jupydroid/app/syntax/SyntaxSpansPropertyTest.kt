package com.jupydroid.app.syntax

import com.jupydroid.app.property.PropertyRuns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a highlighter owes the editor, over the class of text a person types rather than the one
 * example each repair arrived with (ADR-0211).
 *
 * `HighlightTransformation` hands every span straight to `TextFieldBuffer.addStyle(start, end)`, so
 * a span that starts before the text, does not advance, or runs past it is a crash in a cell; and a
 * list out of reading order colours the wrong characters when two spans meet. Those are the
 * interface the renderer uses - nothing here reads a lexer's token stream or a scanner's state.
 *
 * The third rule is the one a person would state about a coloured cell: no character is painted
 * twice. Markdown is the exception the model makes on purpose - a heading's span carries the
 * emphasis written inside it - so there the rule is that spans nest or stand apart, never cross.
 */
class SyntaxSpansPropertyTest {
  @Test
  fun everySpanLiesInsideTheTextAndAdvances() {
    LANGUAGES.forEach { language -> assertEverySpanIsInside(language) }
  }

  @Test
  fun theSpansAreInReadingOrder() {
    LANGUAGES.forEach { language -> assertReadingOrder(language) }
  }

  @Test
  fun noTwoSpansPaintTheSameCharacter() {
    LANGUAGES.forEach { language -> assertNoCharacterPaintedTwice(language) }
  }

  /**
   * A highlighter outlives a keystroke, so a scanner that kept its spans between calls would paint
   * the second render with the first render's text - which the editor would show and no sample
   * input would catch.
   */
  @Test
  fun theSameTextHighlightsTheSameWayTwice() {
    LANGUAGES.forEach { language -> assertSameWayTwice(language) }
  }

  private fun assertEverySpanIsInside(language: SyntaxSources) {
    val highlighter = language.highlighter
    PropertyRuns.forAll(language.sources) { source ->
      val spans = highlighter.spansOf(source)
      spans.forEach { span -> assertInBounds(language, source, span) }
    }
  }

  private fun assertReadingOrder(language: SyntaxSources) {
    val highlighter = language.highlighter
    PropertyRuns.forAll(language.sources) { source ->
      val spans = highlighter.spansOf(source)
      assertEquals("${language.name}: '$source'", spans.sortedBy { it.start }, spans)
    }
  }

  private fun assertNoCharacterPaintedTwice(language: SyntaxSources) {
    val highlighter = language.highlighter
    PropertyRuns.forAll(language.sources) { source ->
      val found = highlighter.spansOf(source)
      val spans = found.sortedBy { it.start }
      if (language.nests) assertNestedOrApart(language, source, spans)
      if (!language.nests) assertApart(language, source, spans)
    }
  }

  private fun assertSameWayTwice(language: SyntaxSources) {
    val highlighter = language.highlighter
    PropertyRuns.forAll(language.sources) { source ->
      val once = highlighter.spansOf(source)
      assertEquals("${language.name}: '$source'", once, highlighter.spansOf(source))
    }
  }

  private fun assertInBounds(language: SyntaxSources, source: String, span: SyntaxSpan) {
    val where = "${language.name}: span $span of '$source' (length ${source.length})"
    assertTrue("$where starts before the text", span.start >= 0)
    assertTrue("$where does not advance", span.end > span.start)
    assertTrue("$where runs past the end", span.end <= source.length)
  }

  private fun assertApart(language: SyntaxSources, source: String, spans: List<SyntaxSpan>) {
    spans.zipWithNext { left, right ->
      assertTrue("${language.name}: $left and $right overlap in '$source'", right.start >= left.end)
    }
  }

  private fun assertNestedOrApart(language: SyntaxSources, source: String, spans: List<SyntaxSpan>) {
    spans.forEachIndexed { at, outer -> assertNothingCrosses(language, source, outer, spans.drop(at + 1)) }
  }

  private fun assertNothingCrosses(language: SyntaxSources, source: String, outer: SyntaxSpan, rest: List<SyntaxSpan>) {
    rest.forEach { inner -> assertNestedOrAfter(language, source, outer, inner) }
  }

  private fun assertNestedOrAfter(language: SyntaxSources, source: String, outer: SyntaxSpan, inner: SyntaxSpan) {
    val apart = inner.start >= outer.end
    val nested = inner.end <= outer.end
    assertTrue("${language.name}: $outer and $inner cross in '$source'", apart || nested)
  }

  private companion object {
    val LANGUAGES: List<SyntaxSources> = syntaxSources()
  }
}
