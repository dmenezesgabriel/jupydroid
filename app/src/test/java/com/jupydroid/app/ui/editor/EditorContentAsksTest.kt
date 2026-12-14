package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.port.CompletionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's list is asked is one value, and the acts on a cell travel inside it.
 *
 * [EditorContent] was told eighteen acts: the fourteen it handed each cell, now the screen's
 * [EditorCellAsks], and the four it answers itself - the frame's focus report, the condition a
 * breakpoint's long-press asks for, a hardware chord, and an appended cell. Both halves are built
 * from acts the screen already holds, so the value compares equal at every recomposition
 * (ADR-0240), and the cell acts ride inside the list's own value because the list is what hands
 * them to every cell.
 *
 * ```
 * EditorContent(reading = reading, asks = EditorContentAsks(cells = editorCellAsks(viewModel), …))
 * ```
 */
class EditorContentAsksTest {
  @Test
  fun theSameAsksTwiceAreOneValue() {
    val first = listAsks()
    val second = listAsks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** What every cell is asked rides inside the list's own value - a different cells value is one. */
  @Test
  fun theCellAsksArePartOfTheValue() {
    assertNotEquals(listAsks(), listAsks(cells = cellsOfTheScreen().copy(onToggleSelected = { })))
  }

  /**
   * Every act the list answers itself is part of the one value: a holder that quietly dropped the
   * appended cell or the chord would leave the footer or the keyboard doing nothing, and nothing on
   * screen would say so.
   */
  @Test
  fun everyListActIsInTheOneValue() {
    assertNotEquals(listAsks(), listAsks(onNotebookChord = { }))
    assertNotEquals(listAsks(), listAsks(onAddCell = { }))
  }

  /** The five acts one notebook list is asked, rebuilt from the same references at each call. */
  private fun listAsks(
    cells: EditorCellAsks = cellsOfTheScreen(),
    onNotebookChord: (NotebookChordIntent) -> Unit = chord,
    onAddCell: (CellKind) -> Unit = addCell,
  ) = EditorContentAsks(
    cells = cells,
    onCellFrameFocused = frameFocused,
    onSetCondition = setCondition,
    onNotebookChord = onNotebookChord,
    onAddCell = onAddCell,
  )

  /** What the screen wires: the fourteen acts on a cell, and no long-press. */
  private fun cellsOfTheScreen() = EditorCellAsks(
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

  private val frameFocused: (String) -> Unit = { }
  private val setCondition: (cellId: String, line: Int, condition: String?) -> Unit = { _, _, _ -> }
  private val chord: (NotebookChordIntent) -> Unit = { }
  private val addCell: (CellKind) -> Unit = { }
  private val ran: (Cell) -> Unit = { }
  private val stopped: () -> Unit = { }
  private val answered: (cellId: String, answer: String) -> Unit = { _, _ -> }
  private val edited: (cellId: String, source: String) -> Unit = { _, _ -> }
  private val tapped: (cellId: String, line: Int) -> Unit = { _, _ -> }
  private val completions: suspend (String, String, Int) -> CompletionResult = { _, _, _ -> CompletionResult.NONE }
  private val actedOn: (String, CellAction, CellEditorText) -> Unit = { _, _, _ -> }
  private val focused: (String, Boolean) -> Unit = { _, _ -> }
  private val selected: (String) -> Unit = { }
  private val editRequested: (String) -> Unit = { }
}
