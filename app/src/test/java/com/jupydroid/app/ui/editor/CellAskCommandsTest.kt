package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The commands that ask the language server rather than edit: each records no undo and leaves the
 * run exactly as it found it, so the menu can call one without a document edit appearing.
 */
class CellAskCommandsTest {
  /**
   * **The hover ask is not an edit**. The surface that raised it answers it (the popup
   * lives beside the caret it asked about, which is [EditorCell]'s scope), so a row that ever
   * reached the operation must change nothing and record no undo entry - `ChooseHeadingLevel`'s
   * own guard, which `applying` keeps for exactly this reachability.
   */
  @Test
  fun symbolInfo_changesNothingAndRecordsNoUndo() {
    val run = markedRun("a", "b")
    val asked = run.applying(CellAction.SymbolInfo)

    assertEquals(run.cells, asked.cells)
    assertEquals(0, asked.undoable.size)
    assertTrue("asking keeps the run, the way the picker's own ask does", asked.selecting)
  }

  /**
   * **The definition ask is not an edit either**. It reaches the language server through
   * [EditorViewModel.cellAction], which never dispatches it here, but a row that ever arrived by
   * another route must change nothing and record no undo entry - [CellAction.SymbolInfo]'s own
   * guard, kept for the same reachability.
   */
  @Test
  fun goToDefinition_changesNothingAndRecordsNoUndo() {
    val run = markedRun("a", "b")
    val asked = run.applying(CellAction.GoToDefinition)

    assertEquals(run.cells, asked.cells)
    assertEquals(0, asked.undoable.size)
    assertTrue("asking keeps the run, the way the hover ask does", asked.selecting)
  }

  /**
   * **The format ask is not an [applying] edit either**. It reaches the language server
   * through [EditorViewModel.cellAction] and lands through [NotebookCellEdits.cellFormatted],
   * so a row arriving here by any other route has nothing to change -
   * [CellAction.GoToDefinition]'s own guard, kept for the same reachability.
   */
  @Test
  fun formatCell_changesNothingAndRecordsNoUndo() {
    val run = markedRun("a", "b")
    val asked = run.applying(CellAction.FormatCell)

    assertEquals(run.cells, asked.cells)
    assertEquals(0, asked.undoable.size)
    assertTrue("asking keeps the run, the way the jump does", asked.selecting)
  }

  /**
   * **The rename ask is not an [applying] edit either**. The row is answered by the
   * surface (its dialog needs the caret), and the dialog's `RenameTo` reaches the language
   * server through [EditorViewModel.cellAction], so neither arriving here may change a cell -
   * [CellAction.FormatCell]'s own guard, kept for the same reachability.
   */
  @Test
  fun renameAsk_changesNothingAndRecordsNoUndo() {
    val run = markedRun("a", "b")

    val row = run.applying(CellAction.RenameSymbol)
    val confirmed = run.applying(CellAction.RenameTo("summed"))

    assertEquals(run.cells, row.cells)
    assertEquals(run.cells, confirmed.cells)
    assertEquals(0, row.undoable.size + confirmed.undoable.size)
    assertTrue("asking keeps the run, the way the format ask does", confirmed.selecting)
  }
}
