package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.EditorSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's bottom bar is told is one value when the same screen is read twice.
 *
 * [EditorBottomBars] took seven parameters - the notebook's state, the editor settings it draws
 * with, the focused cell's input, whether a side panel is already up, and the two acts on it - and
 * the four values are now one reading (ADR-0239). Compose decides whether to skip the bar by
 * comparing it, so two readings built from one screen have to compare equal or the bar is reached
 * at every recomposition of the screen above it.
 *
 * ```
 * EditorBottomBars(reading = EditorBottomReading(state = state, input = input), viewModel = …)
 * ```
 */
class EditorBottomReadingTest {
  @Test
  fun theSameBottomBarTwiceIsOneValue() {
    val first = bottomBar()
    val second = bottomBar()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * A two-pane window draws no variables toggle on the debugger's bar, because its side panel
   * already shows the stack - so the pane count is part of what the bar is told, not a fact of the
   * window it could read for itself.
   */
  @Test
  fun aSecondPaneIsAnotherBottomBar() {
    assertNotEquals(bottomBar(), bottomBar(twoPane = true))
  }

  /**
   * The symbol row is one of the three bars [editorBottomBar] picks, and turning it off is what
   * puts the kernel bar up instead - so the setting that decides it is part of the reading.
   */
  @Test
  fun aHiddenSymbolRowIsAnotherBottomBar() {
    assertNotEquals(bottomBar(), bottomBar(editorSettings = EditorSettings(symbolRowShown = false)))
  }

  /** The rule reads the notebook's mode, so a notebook being typed into is another reading. */
  @Test
  fun aNotebookInAnotherModeIsAnotherBottomBar() {
    assertNotEquals(bottomBar(), bottomBar(state = EditorUiState(mode = CellMode.EDIT)))
  }

  /**
   * The focused input is carried as the screen's own instance - one `remember`ed value - and a
   * reading built around a fresh one never compares equal. Pinned because that is the failure a
   * caller constructing it per recomposition would cause, and it is why the field's reading makes
   * its own input nullable rather than defaulted.
   */
  @Test
  fun aFreshInputIsNeverTheSameBottomBar() {
    assertNotEquals(bottomBar(cellInput = FocusedCellInput()), bottomBar(cellInput = FocusedCellInput()))
  }

  /** The four values one screen hands its bottom bar, rebuilt from the same references at each call. */
  private fun bottomBar(
    state: EditorUiState = EditorUiState(),
    editorSettings: EditorSettings = EditorSettings(),
    cellInput: FocusedCellInput = input,
    twoPane: Boolean = false,
  ) = EditorBottomReading(state = state, settings = editorSettings, input = cellInput, twoPane = twoPane)

  private val input = FocusedCellInput()
}
