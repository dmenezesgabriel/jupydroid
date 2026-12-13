package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.EditorSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a collapsed heading means to a command: collapse all and expand all, the operand a
 * destructive command takes, a run that must not land on a cell nothing draws, and the single
 * undo entry a collapse of every heading makes.
 */
class CellHeadingCommandsTest {
  // --- collapse all / expand all --------------------------------------------------

  /**
   * `collapseAllHeadings` sets every heading and nothing else - it filters on
   * `getHeadingInfo(cell).isHeading` (`actions.tsx:2221-2232`), so the code cells between them are
   * hidden by *being in a section* rather than by being touched.
   */
  @Test
  fun collapseAllSetsEveryHeadingAndLeavesOnlyTheHeadingsOnScreen() {
    val collapsed = notebook.withAllHeadingsCollapsed()

    assertEquals(listOf("h1", "h2", "h1b"), collapsed.cells.filter { it.headingCollapsed }.map { it.id })
    assertEquals(setOf("a", "h2", "b", "c"), collapsed.hiddenCellIds)
  }

  /**
   * `notebook.activeCellIndex = 0` is the command's last line before its state is handled
   * (`actions.tsx:2229`), and the first cell is the one cell no collapse can reach - nothing is
   * above it to own it.
   */
  @Test
  fun collapseAllPutsTheHeadOnTheFirstCell() {
    val collapsed = notebook.copy(selectedCellId = "b", anchorCellId = "c").withAllHeadingsCollapsed()

    assertEquals("h1", collapsed.selectedCellId)
    assertNull(collapsed.anchorCellId)
  }

  @Test
  fun expandAllClearsEveryHeadingSoNothingIsHidden() {
    val expanded = notebook.withAllHeadingsCollapsed().withAllHeadingsExpanded()

    assertEquals(emptySet<String>(), expanded.hiddenCellIds)
    assertTrue(expanded.cells.none { it.headingCollapsed })
  }

  /**
   * `expandAllHeadings` does **not** touch `activeCellIndex` - only its opposite does
   * (`actions.tsx:2238-2246`), and it needs to: nothing it does can hide the head.
   */
  @Test
  fun expandAllLeavesTheHeadWhereItIs() {
    val marked = notebook.withAllHeadingsCollapsed().copy(selectedCellId = "h1b", anchorCellId = "h2")

    val expanded = marked.withAllHeadingsExpanded()

    assertEquals("h1b", expanded.selectedCellId)
    assertEquals("h2", expanded.anchorCellId)
  }

  /**
   * Returning **this** when nothing changed is load-bearing rather than an optimisation: a notebook
   * with no headings would otherwise be marked dirty and rewritten for having been looked at, which
   * is [withMarkdownRendered]'s reason as well as this one's.
   */
  @Test
  fun neitherCommandDirtiesANotebookItChangesNothingIn() {
    val prose = EditorUiState(cells = listOf(code("a"), md("p", "just prose")), loaded = true)

    assertEquals(prose, prose.withAllHeadingsCollapsed())
    assertEquals(prose, prose.withAllHeadingsExpanded())
    assertEquals(
      notebook.withAllHeadingsCollapsed(),
      notebook.withAllHeadingsCollapsed().withAllHeadingsCollapsed(),
    )
  }

  // --- a collapsed heading behaves as its section ---------------------------------

  /**
   * `Private.selectedCells` adds a collapsed heading's children to the operand
   * (`actions.tsx:3103-3130`), so what is copied, cut, duplicated or deleted is the whole section -
   * the cells nobody can see included, because that is what "this heading" means on screen.
   */
  @Test
  fun theOperandOfADestructiveCommandTakesTheHiddenSectionWithIt() {
    val collapsed = notebook.withHeadingCollapsed("h1", collapsed = true).copy(selectedCellId = "h1")

    assertEquals(listOf("h1", "a", "h2", "b"), collapsed.operandOf(CellAction.Delete))
    assertEquals(listOf("h1", "a", "h2", "b"), collapsed.operandOf(CellAction.Copy))
    assertEquals(listOf("h1", "a", "h2", "b"), collapsed.operandOf(CellAction.Cut))
    assertEquals(listOf("h1", "a", "h2", "b"), collapsed.operandOf(CellAction.Duplicate))
  }

  /**
   * **And only those four.** `changeCellType`, `mergeCells`, `moveCells`, `clearOutputs` and every
   * collapse iterate `isSelectedOrActive` with no expansion at all - the two functions that expand
   * are `Private.selectedCells` and `deleteCells`, and nothing else calls either.
   */
  @Test
  fun everyOtherCommandMeansTheHeadingAloneEvenCollapsed() {
    val collapsed = notebook.withHeadingCollapsed("h1", collapsed = true).copy(selectedCellId = "h1")

    assertEquals(listOf("h1"), collapsed.operandOf(CellAction.ChangeKind(CellKind.CODE)))
    assertEquals(listOf("h1"), collapsed.operandOf(CellAction.Move(CellMove.DOWN)))
    assertEquals(listOf("h1"), collapsed.operandOf(CellAction.ClearOutputs))
    assertEquals(listOf("h1"), collapsed.operandOf(CellAction.ToggleHeadingCollapse))
  }

  /** An expanded heading owns nothing extra: the section is visible and selectable on its own. */
  @Test
  fun anExpandedHeadingIsJustACell() {
    assertEquals(listOf("h1"), notebook.copy(selectedCellId = "h1").operandOf(CellAction.Delete))
  }

  /** A run already covering the section does not gain its cells twice, and stays in document order. */
  @Test
  fun aRunThatAlreadyHoldsTheSectionIsUnchanged() {
    val collapsed = notebook
      .withHeadingCollapsed("h2", collapsed = true)
      .copy(anchorCellId = "h1", selectedCellId = "h1b")

    assertEquals(listOf("h1", "a", "h2", "b", "h1b"), collapsed.operandOf(CellAction.Cut))
  }

  /** Deleting a collapsed heading takes the section with it - `deleteCells` (`actions.tsx:3340-3365`). */
  @Test
  fun deletingACollapsedHeadingDeletesItsSection() {
    val collapsed = notebook.withHeadingCollapsed("h1", collapsed = true).copy(selectedCellId = "h1")

    val deleted = collapsed.applying(CellAction.Delete)

    assertEquals(listOf("h1b", "c"), deleted.cells.map { it.id })
  }

  /** And one undo brings the whole section back, because it was one operation. */
  @Test
  fun undoingThatDeleteBringsTheWholeSectionBack() {
    val collapsed = notebook.withHeadingCollapsed("h1", collapsed = true).copy(selectedCellId = "h1")

    val restored = collapsed.applying(CellAction.Delete).undoneCellOperation()

    assertEquals(notebook.cells.map { it.id }, restored.cells.map { it.id })
  }

  /**
   * **Paste lands after the children, not directly after the heading.** `addCells`'s `'below'`
   * branch adds `numberChildNodes` to the index (`actions.tsx:1590-1612`), so a paste under a
   * collapsed heading does not land inside a section nobody can see.
   */
  @Test
  fun pasteBelowACollapsedHeadingLandsAfterItsSection() {
    val collapsed = notebook
      .withHeadingCollapsed("h1", collapsed = true)
      .copy(selectedCellId = "h1", clipboard = listOf(Cell("clip", CellKind.CODE, "pasted")))

    val pasted = collapsed.applying(CellAction.Paste)

    // By source and not by id: a *copied* cell is given a fresh one, and only a cut code cell keeps
    // the id it had (`actions.tsx:1666-1677`). Where it landed is the claim here.
    assertEquals(4, pasted.cells.indexOfFirst { it.source == "pasted" })
    assertEquals(notebook.cells.map { it.id }, pasted.cells.filterNot { it.source == "pasted" }.map { it.id })
  }

  // --- the marked run, which must not end up on a cell nothing draws ----------------------

  /**
   * The reference never faces this: `toggleCurrentHeadingCollapse` acts on the *active* cell
   * (`actions.tsx:2440-2455`), so the only cell that matters is the heading, and it stays visible.
   * Here a heading inside a marked run can swallow the head - and a head nothing draws is one the
   * ranged runs would still compute their range from.
   */
  @Test
  fun collapsingAHeadingOverTheHeadPutsTheHeadOnTheHeading() {
    val marked = notebook.copy(anchorCellId = "h1", selectedCellId = "b")

    val collapsed = marked.withHeadingCollapsed("h1", collapsed = true)

    assertEquals("h1", collapsed.selectedCellId)
    assertNull(collapsed.anchorCellId)
  }

  /** A run whose ends are both on screen keeps them, and keeps being a run. */
  @Test
  fun collapsingAHeadingBelowTheRunLeavesItAlone() {
    val marked = notebook.copy(anchorCellId = "h1", selectedCellId = "h1b")

    val collapsed = marked.withHeadingCollapsed("h1b", collapsed = true)

    assertEquals("h1b", collapsed.selectedCellId)
    assertEquals("h1", collapsed.anchorCellId)
  }

  /**
   * `setHeadingCollapse` bails unless the cell *is* a markdown heading - *"otherwise collapsing and
   * uncollapsing already hidden stuff can cause some funny looking bugs"* (`actions.tsx:2364-2372`).
   */
  @Test
  fun aCellThatIsNotAHeadingCannotBeCollapsed() {
    assertEquals(notebook, notebook.withHeadingCollapsed("a", collapsed = true))
  }

  /**
   * `notebook:collapse-all-headings` and `notebook:expand-all-headings` are one method because
   * they differ in exactly the direction - [NotebookCellEdits.setAllHeadingsCollapsed] picks the
   * transform, and either direction is one undoable entry like every other cell operation.
   */
  @Test
  fun collapsingEveryHeadingThroughTheEditsCollapsesThemAsOneEntry() = runTest {
    val state = MutableStateFlow(notebook)
    editsOf(state).setAllHeadingsCollapsed(collapsed = true)

    val after = state.value
    val cells = after.cells
    val collapsed = cells.filter { it.headingCollapsed }
    assertEquals(listOf("h1", "h2", "h1b"), collapsed.map { it.id })
    val undoable = after.undoable
    assertEquals(1, undoable.size)
  }

  @Test
  fun expandingEveryHeadingThroughTheEditsExpandsThem() = runTest {
    val state = MutableStateFlow(notebook.withAllHeadingsCollapsed())

    editsOf(state).setAllHeadingsCollapsed(collapsed = false)

    val after = state.value
    val cells = after.cells
    assertTrue(cells.none { it.headingCollapsed })
  }

  private fun TestScope.editsOf(state: MutableStateFlow<EditorUiState>) = NotebookCellEdits(
    state,
    DocumentAutosave(TestScope(testScheduler), MutableStateFlow(EditorSettings()), { false }) {},
  )
}
