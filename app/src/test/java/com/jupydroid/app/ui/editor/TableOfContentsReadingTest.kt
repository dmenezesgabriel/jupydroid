package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one table-of-contents surface draws is one value when the same surface is read twice.
 *
 * [TableOfContentsPanel] took six parameters - four readings and two acts - and the readings travel
 * as [TableOfContentsReading] while the acts travel as [TableOfContentsAsks] (ADR-0245, ADR-0246).
 *
 * ```
 * TableOfContentsPanel(reading = TableOfContentsReading(expanded = true, headings = listOf(…)), asks = …)
 * ```
 */
class TableOfContentsReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Another heading list is another reading - the rows are what the surface draws. */
  @Test
  fun anotherHeadingListIsAnotherReading() {
    assertNotEquals(reading(), reading(headings = listOf(TocHeading("c2", 1, "Chapter two"))))
  }

  /** Whether the surface is open decides whether anything renders, so it is part of the reading. */
  @Test
  fun aClosedSurfaceIsAnotherReading() {
    assertNotEquals(reading(), reading(expanded = false))
  }

  /** The numbering option changes each prefix, so it is part of the reading. */
  @Test
  fun anotherNumberingIsAnotherReading() {
    assertNotEquals(reading(), reading(numbering = TocNumbering(numberHeaders = true)))
  }

  /** A popup draws the same rows on another surface, so presentation is part of the reading. */
  @Test
  fun anotherPresentationIsAnotherReading() {
    assertNotEquals(reading(), reading(presentation = CellActionPresentation.MENU))
  }

  private fun reading(
    expanded: Boolean = true,
    headings: List<TocHeading> = listOf(TocHeading("c1", 1, "Chapter one")),
    numbering: TocNumbering = TocNumbering(),
    presentation: CellActionPresentation = CellActionPresentation.SHEET,
  ) = TableOfContentsReading(
    expanded = expanded,
    headings = headings,
    numbering = numbering,
    presentation = presentation,
  )
}
