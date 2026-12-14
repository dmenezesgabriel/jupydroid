package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the screen hands the notebook's top bars is one value, so the bar that reads it can be
 * skipped when nothing it draws has changed.
 *
 * [EditorTopBars] decides which of three bars is up; what this notebook's shell offers that
 * decision - the outline it lists, the two side panels it can activate, a heading jump, a folder
 * browse and how far the document has been read - is one value rather than seven parameters
 * (ADR-0239), built where [EditorScreen] already holds every piece.
 *
 * ```
 * EditorTopBars(state, viewModel, DocumentBarSurroundings(tableOfContentsHeadings = headings))
 * ```
 */
class DocumentBarSurroundingsTest {
  @Test
  fun theSameSurroundingsTwiceAreOneValue() {
    val first = documentBarSurroundings()
    val second = documentBarSurroundings()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * A compact window has no side area, so both panels are `null` there - and that is a different
   * value from a two-pane window's, which is what puts the table of contents button up.
   */
  @Test
  fun aShellWithNoSideAreaIsAnotherValueThanOneWithAPanel() {
    assertNotEquals(documentBarSurroundings(), documentBarSurroundings(onShowTableOfContents = showPanel))
  }

  /** The breadcrumb's row goes with the scroll, so the reading is part of the value. */
  @Test
  fun aBarSlidFurtherIsAnotherSurroundings() {
    assertNotEquals(documentBarSurroundings(), documentBarSurroundings(collapsibleRegion = 1f))
  }

  /**
   * And the jump the screen rebuilds on every recomposition is *not* one value - which is why
   * `EditorTopBars` reads it through `rememberUpdatedState` rather than keying its `remember` on
   * this value. Pinned here so the reason stays checkable (ADR-0240).
   */
  @Test
  fun aJumpTheScreenRebuildsIsNotTheSameValue() {
    var jumped = 0
    fun surroundings() = documentBarSurroundings(onHeadingSelected = { jumped++ })

    assertNotEquals(surroundings(), surroundings())
  }

  /** The seven things one notebook's shell offers its top bars, rebuilt at each call. */
  private fun documentBarSurroundings(
    collapsibleRegion: Float = 0.5f,
    onShowTableOfContents: (() -> Unit)? = null,
    onHeadingSelected: (String) -> Unit = headingSelected,
  ) = DocumentBarSurroundings(
    tableOfContentsHeadings = listOf(TocHeading(cellId = "cell-1", level = 1, text = "Intro")),
    tocNumbering = TocNumbering(numberHeaders = true),
    collapsibleRegion = collapsibleRegion,
    onShowTableOfContents = onShowTableOfContents,
    onShowDebugger = null,
    onHeadingSelected = onHeadingSelected,
    onGoToFolder = goToFolder,
  )

  private val headingSelected: (String) -> Unit = { }
  private val goToFolder: (String) -> Unit = { }
  private val showPanel: () -> Unit = { }
}
