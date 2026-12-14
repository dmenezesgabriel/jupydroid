package com.jupydroid.app.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the shell's replace row is asked to do is one value when its panel reads it twice.
 *
 * [SearchReplaceRow] was told eight things - the four it draws with and the four acts - and only the
 * acts are grouped, because four readings and one value is five (ADR-0240's rule, and the count's
 * threshold). The panel's lazy item builds it once from the `viewModel` it holds, so Compose
 * compares a value rather than four lambdas.
 *
 * ```
 * SearchReplaceRow(shown = true, replaceText = "", preserveCase = false, replaceAllEnabled = false,
 *   asks = SearchReplaceAsks(…))
 * ```
 */
class SearchReplaceAsksTest {
  @Test
  fun theSameReplaceActsTwiceAreOneValue() {
    val first = replaceAsks()
    val second = replaceAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The failure mode, pinned: an act the row's caller builds while composing is a new lambda at
   * every recomposition, so the value compares unequal and the row is reached with its panel.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val typed = mutableListOf<String>()
    fun asks() = SearchReplaceAsks(
      onToggleShown = shownToggled,
      onReplaceTextChanged = { typed += it },
      onTogglePreserveCase = preserveCaseToggled,
      onReplaceAll = replaceAll,
    )

    assertNotEquals(asks(), asks())
  }

  /** The four acts one panel holds, rebuilt from the same references at each call. */
  private fun replaceAsks() = SearchReplaceAsks(
    onToggleShown = shownToggled,
    onReplaceTextChanged = replaceTextChanged,
    onTogglePreserveCase = preserveCaseToggled,
    onReplaceAll = replaceAll,
  )

  private val shownToggled: () -> Unit = { }
  private val replaceTextChanged: (String) -> Unit = { }
  private val preserveCaseToggled: () -> Unit = { }
  private val replaceAll: () -> Unit = { }
}
