package com.jupydroid.app.ui.editor

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.FocusRequester
import com.jupydroid.app.domain.model.EditorSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's list draws by is one value while the same document is read twice.
 *
 * [EditorContent] was told twenty-six things - seven values, eighteen acts and its modifier - and
 * the seven values are now one reading (ADR-0239). Compose decides whether to skip a composable by
 * comparing its arguments, so two readings built from one document have to compare equal, or the
 * list's every cell is reached whenever the screen above it is.
 *
 * ```
 * EditorContent(reading = EditorContentReading(state = state, cellInput = input, …), asks = …)
 * ```
 */
class EditorContentReadingTest {
  @Test
  fun theSameListTwiceIsOneReading() {
    val first = listReading()
    val second = listReading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The document is what the list draws, so a different read of it is a different value. */
  @Test
  fun anotherDocumentIsAnotherReading() {
    val other = EditorContentReading(EditorUiState(loaded = true), input, listState = scroll, headFocus = head)

    assertNotEquals(listReading(), other)
  }

  /**
   * The heading numbers are the document's and are counted once for it, so another numbering - or
   * another outline - redraws every heading's prefix.
   */
  @Test
  fun anotherNumberingIsAnotherReading() {
    val other = EditorContentReading(
      document,
      input,
      tocNumbering = TocNumbering(numberHeaders = true),
      listState = scroll,
      headFocus = head,
    )

    assertNotEquals(listReading(), other)
  }

  @Test
  fun anotherTableOfContentsIsAnotherReading() {
    val heading = TocHeading(cellId = "cell-1", level = 1, text = "One")
    val other = EditorContentReading(
      document,
      input,
      tocHeadings = listOf(heading),
      listState = scroll,
      headFocus = head,
    )

    assertNotEquals(listReading(), other)
  }

  /** The editor preferences every cell draws with, as the cell's own reading carries them. */
  @Test
  fun anotherSettingIsAnotherReading() {
    val other = EditorContentReading(
      document,
      input,
      settings = EditorSettings(lineNumbersShown = false),
      listState = scroll,
      headFocus = head,
    )

    assertNotEquals(listReading(), other)
  }

  /**
   * The focused input is the screen's own `remember`ed instance, and a reading built around a fresh
   * one never compares equal. [EditorCellReadingTest] pins the same fact one level down, and it is
   * why this member has no default.
   */
  @Test
  fun aFreshInputIsNeverTheSameReading() {
    val first = EditorContentReading(document, FocusedCellInput(), listState = scroll, headFocus = head)
    val second = EditorContentReading(document, FocusedCellInput(), listState = scroll, headFocus = head)

    assertNotEquals(first, second)
  }

  /**
   * The scroll position is part of the value because a second list state is a second document
   * position - the table of contents' jump and the key-driven scroll both aim the one the screen
   * hoists.
   */
  @Test
  fun anotherScrollPositionIsAnotherReading() {
    val first = EditorContentReading(document, input, listState = LazyListState(), headFocus = head)
    val second = EditorContentReading(document, input, listState = LazyListState(), headFocus = head)

    assertNotEquals(first, second)
  }

  /** The seven values one notebook list draws by, built from the same references at each call. */
  private fun listReading() = EditorContentReading(document, input, listState = scroll, headFocus = head)

  private val document = EditorUiState(loaded = false)
  private val input = FocusedCellInput()
  private val scroll = LazyListState()
  private val head = FocusRequester()
}
