package com.jupydroid.app.ui.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which of the two Jupyter oranges the Notebook letter is drawn in: the brand one on a dark card,
 * and the darkened one that clears WCAG's 3:1 large-text floor on the light card.
 */
class NotebookLetterTest {
  @Test
  fun aDarkCardKeepsTheVerbatimBrandOrange() {
    assertEquals(NOTEBOOK_LETTER_DARK, notebookLetterFor(darkCard = true))
  }

  @Test
  fun aLightCardTakesTheShiftedOrange() {
    assertEquals(NOTEBOOK_LETTER_LIGHT, notebookLetterFor(darkCard = false))
  }
}
