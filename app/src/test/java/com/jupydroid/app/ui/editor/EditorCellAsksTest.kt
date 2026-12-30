package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.port.CompletionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What a cell is asked to do is one value while the list asks the same thing of every cell.
 *
 * The acts take the cell id as their first argument, so one holder serves the whole list: it is
 * built by the screen's own wiring (`editorContentAsks`) and handed to each cell, which binds its
 * own id where it already binds its language asks (ADR-0246). Compose skips a cell by comparing
 * this value, so a holder built from acts the caller holds compares equal at every recomposition,
 * and one built around a lambda the caller creates on the spot does not.
 *
 * ```
 * val asks = EditorCellAsks(onRunCell = runCell, onStop = stopCell, …)
 * assertEquals(asks, EditorCellAsks(onRunCell = runCell, onStop = stopCell, …))
 * ```
 */
class EditorCellAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = cellAsks()
    val second = cellAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * Four asks are only answered by a caller that has something to say - the two language
   * questions, the caret's two reports - so most lists omit them. The defaults have to be the same
   * values on both sides, or every cell recomposes against itself for no reason.
   */
  @Test
  fun theFourAsksNoCallerGaveAreTheSameValueEveryTime() {
    assertEquals(cellAsks(), cellAsks())
  }

  /**
   * The one act no screen can wire: a long-press opens the condition dialog the *list* draws, so
   * `EditorContent` replaces it with its own remembered handler rather than receiving it. The
   * default has to be one value, or the holder the list remembers against would never compare
   * equal and every cell of it would recompose for nothing.
   */
  @Test
  fun theLongPressNoScreenCanWireIsTheSameValueEveryTime() {
    assertEquals(theScreenWires(), theScreenWires())
  }

  /**
   * The failure mode, pinned: an act built around something the caller captures while composing is
   * a new lambda at every recomposition, so the holder compares unequal and every cell is reached
   * whenever the list is. That is why the list's own long-press is remembered rather than built
   * inline.
   */
  @Test
  fun anActBuiltAroundItsOwnCaptureIsNotTheSameValue() {
    val reported = mutableListOf<String>()

    assertNotEquals(cellAsks(), cellAsks(onEditCell = { _, source -> reported += source }))
  }

  /**
   * Every act is part of the one value: a holder that quietly dropped the breakpoint tap or the
   * caret's report would leave that act doing nothing, and nothing on screen would say so.
   */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(cellAsks(), cellAsks(onToggleSelected = {}))
  }

  /**
   * The ten acts a screen wires; the long-press is the one left to the list that draws the dialog.
   */
  private fun theScreenWires() = EditorCellAsks(
    onRunCell = ran,
    onStop = stopped,
    onAnswerInput = answered,
    onEditCell = edited,
    onToggleBreakpoint = tapped,
    completionsAt = completions,
    onCellAction = actedOn,
    onCellFocusChanged = focused,
    onToggleSelected = selected,
    onMarkdownEditRequested = editRequested,
  )

  /** The eleven acts a list holds, rebuilt from the same references at each call. */
  private fun cellAsks(
    onEditCell: (cellId: String, source: String) -> Unit = edited,
    onToggleSelected: (cellId: String) -> Unit = selected,
  ) = EditorCellAsks(
    onRunCell = ran,
    onStop = stopped,
    onAnswerInput = answered,
    onEditCell = onEditCell,
    onToggleBreakpoint = tapped,
    onGutterLongPress = longPressed,
    completionsAt = completions,
    onCellAction = actedOn,
    onCellFocusChanged = focused,
    onToggleSelected = onToggleSelected,
    onMarkdownEditRequested = editRequested,
  )

  private val ran: (Cell) -> Unit = { }
  private val stopped: () -> Unit = { }
  private val answered: (cellId: String, answer: String) -> Unit = { _, _ -> }
  private val edited: (cellId: String, source: String) -> Unit = { _, _ -> }
  private val tapped: (cellId: String, line: Int) -> Unit = { _, _ -> }
  private val longPressed: (cellId: String, line: Int) -> Unit = { _, _ -> }
  private val completions: suspend (String, String, Int) -> CompletionResult = { _, _, _ -> CompletionResult.NONE }
  private val actedOn: (String, CellAction, CellEditorText) -> Unit = { _, _, _ -> }
  private val focused: (String, Boolean) -> Unit = { _, _ -> }
  private val selected: (String) -> Unit = { }
  private val editRequested: (String) -> Unit = { }
}
