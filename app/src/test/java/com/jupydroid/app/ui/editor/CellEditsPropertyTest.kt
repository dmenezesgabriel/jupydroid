package com.jupydroid.app.ui.editor

import androidx.compose.ui.text.TextRange
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.property.PropertyRuns
import org.jetbrains.jetCheck.Generator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The five cell transforms over the class of documents and asks a menu can carry, rather than the
 * one example each repair arrived with (ADR-0211).
 *
 * The transforms are called directly, with the new ids handed in, which is how they are written -
 * `CellEdits`: "new ids arrive as parameters rather than being generated here" - so a counterexample
 * names an input a caller can produce. [EditorUiState.applyingFrom] is the surface only for the two
 * asks, where what is pinned is that nothing happens at all.
 *
 * The oracle is always the document a call returns (see [NotebookSnapshot]): the ids in order, the
 * sources, the three result maps. Nothing here reads a transform's private helper, an undo entry's
 * field or a `sourceRevisions` counter - a property asserts what a caller observes (ADR-0211).
 */
class CellEditsPropertyTest {
  @Test
  fun anInsertedCellLandsDirectlyBesideTheCellItWasAskedFrom() {
    PropertyRuns.forAll(cellsWithAPosition()) { (cells, drawn) ->
      val at = drawn.coerceIn(0, cells.lastIndex)
      val state = notebookOf(cells)
      assertInsertedBelow(state, cells[at], at)
      assertInsertedAbove(state, cells[at], at)
    }
  }

  /**
   * The new cell is the one *after* the cell the menu was opened on and every other id keeps its
   * place - `insertCellBelow`'s `activeCellIndex = newIndex` (`actions.tsx:541`).
   */
  private fun assertInsertedBelow(state: EditorUiState, target: Cell, at: Int) {
    val ids = snapshotOf(state).cellIds
    val below = state.withCellInserted(target.id, CellKind.RAW, "n0")
    val expected = ids.take(at + 1) + "n0" + ids.drop(at + 1)
    assertEquals("below '${target.id}'", expected, snapshotOf(below).cellIds)
    val added = below.cells[at + 1]
    assertEquals(CellKind.RAW, added.kind)
    assertEquals("", added.source)
  }

  /** [assertInsertedBelow]'s mirror, one index up (`actions.tsx:569`). */
  private fun assertInsertedAbove(state: EditorUiState, target: Cell, at: Int) {
    val ids = snapshotOf(state).cellIds
    val above = state.withCellInsertedAbove(target.id, CellKind.MARKDOWN, "n1")
    val expected = ids.take(at) + "n1" + ids.drop(at)
    assertEquals("above '${target.id}'", expected, snapshotOf(above).cellIds)
    assertEquals(CellKind.MARKDOWN, above.cells[at].kind)
  }

  @Test
  fun aMovedRunShiftsByOneAndKeepsItsOrder() {
    PropertyRuns.forAll(moveCases()) { case -> assertMoved(case) }
  }

  /**
   * A run moves as a **block** (`move`, `actions.tsx:586-610`): the cells are a permutation, the
   * run's own order survives, and the one cell it stepped over ends adjacent on the other side. A
   * run already against that end moves nothing, which is the branch this would otherwise read as a
   * failure.
   */
  private fun assertMoved(case: MoveCase) {
    val cells = case.cells
    val drawn = case.at
    val at = drawn.coerceIn(0, cells.lastIndex)
    val last = (at + case.length - 1).coerceAtMost(cells.lastIndex)
    val run = cells.subList(at, last + 1)
    val runIds = run.map { it.id }
    val state = notebookOf(cells)
    val ids = snapshotOf(state).cellIds
    val movedIds = snapshotOf(state.withCellsMoved(runIds, case.move)).cellIds
    val steppedOver = steppedOver(at, last, case.move)
    if (steppedOver !in ids.indices) {
      assertEquals("a run against that end moved", ids, movedIds)
      return
    }
    assertMovedRun(ids, movedIds, runIds, ids[steppedOver], case.move)
  }

  private fun assertMovedRun(
    ids: List<String>,
    movedIds: List<String>,
    runIds: List<String>,
    neighbour: String,
    move: CellMove,
  ) {
    assertEquals("cells were lost or gained", ids.sorted(), movedIds.sorted())
    assertEquals("the run's order", runIds, movedIds.filter { it in runIds })
    val expectedNeighbour = when (move) {
      CellMove.UP -> movedIds.indexOf(runIds.last()) + 1
      CellMove.DOWN -> movedIds.indexOf(runIds.first()) - 1
    }
    assertEquals("the cell the run stepped over", expectedNeighbour, movedIds.indexOf(neighbour))
  }

  /** The neighbour a run of [at]..[last] steps over, which is off the list when it is against it. */
  private fun steppedOver(at: Int, last: Int, move: CellMove): Int = when (move) {
    CellMove.UP -> at - 1
    CellMove.DOWN -> last + 1
  }

  @Test
  fun deletingNeverLeavesANotebookWithNothingToTypeInto() {
    PropertyRuns.forAll(deleteCases()) { case -> assertDeleted(case) }
  }

  /**
   * The survivors are exactly the cells the run did not name, in order; deleting them all leaves
   * one fresh cell, because a notebook with nothing to type into is not a notebook
   * (`deleteCells`, `actions.tsx:3391`); and a deleted cell takes its results with it.
   */
  private fun assertDeleted(case: DeleteCase) {
    val cells = case.cells
    val drawn = case.at
    val at = drawn.coerceIn(0, cells.lastIndex)
    val last = (at + case.count - 1).coerceAtMost(cells.lastIndex)
    val run = cells.subList(at, last + 1)
    val going = run.map { it.id }
    val state = notebookOf(cells)
    val document = snapshotOf(state.withCellsDeleted(going, "r0"))
    val expected = survivorsOf(cells, going).ifEmpty { listOf("r0") }
    assertEquals("the cells that were left", expected, document.cellIds)
    val keys = document.resultKeys
    assertTrue("a deleted cell kept a result", keys.none { it in going })
  }

  @Test
  fun mergingFoldsTheRunInOrderUnderTheFirstCellsKind() {
    PropertyRuns.forAll(mergeCases()) { case -> assertMerged(case) }
  }

  /**
   * A run of more than one folds itself where it sits and takes its type from its **first** cell
   * (`mergeCells`, `actions.tsx:345-470`); a single cell reaches past itself in the direction the
   * menu named, and a cell against that end has nothing to reach and stays.
   */
  private fun assertMerged(case: MergeCase) {
    val cells = case.cells
    val drawn = case.at
    val at = drawn.coerceIn(0, cells.lastIndex)
    val last = (at + case.length - 1).coerceAtMost(cells.lastIndex)
    val run = cells.subList(at, last + 1)
    val runIds = run.map { it.id }
    val state = notebookOf(cells)
    val merged = state.withCellsMerged(runIds, case.into, "m0")
    val span = expectedSpan(cells, at, last, case.into)
    if (span == null) {
      assertEquals("a merge with no neighbour changed the notebook", snapshotOf(state), snapshotOf(merged))
      return
    }
    assertFolded(cells, snapshotOf(merged), span)
  }

  private fun assertFolded(cells: List<Cell>, document: NotebookSnapshot, span: ExpectedMerge) {
    val ids = cells.map { it.id }
    val expected = ids.take(span.from) + "m0" + ids.drop(span.to + 1)
    assertEquals("the merged cell's place", expected, document.cellIds)
    val merged = document.cells[span.from]
    assertEquals("the merged text", foldedTextOf(cells, span), merged.source)
    assertEquals("the merged kind", cells[span.primary].kind, merged.kind)
    val folded = cells.subList(span.from, span.to + 1)
    val foldedCellIds = folded.map { it.id }
    val foldedIds = foldedCellIds.toSet()
    val keys = document.resultKeys
    assertTrue("a folded cell's results survived", keys.none { it in foldedIds })
    assertTrue("the merged cell carries a result", "m0" !in keys)
  }

  /** Which cells a merge folds and which of them decides the type - the rule, not the helper's copy. */
  private fun expectedSpan(cells: List<Cell>, at: Int, last: Int, into: MergeInto): ExpectedMerge? {
    if (last > at) return ExpectedMerge(at, last, at)
    val neighbour = neighbourOf(at, into)
    val folded = cells.getOrNull(neighbour)
    return folded?.let { ExpectedMerge(minOf(at, neighbour), maxOf(at, neighbour), at) }
  }

  /** The cell a one-cell merge reaches for, which is off either end when the cell is against it. */
  private fun neighbourOf(at: Int, into: MergeInto): Int = when (into) {
    MergeInto.ABOVE -> at - 1
    MergeInto.BELOW -> at + 1
  }

  private fun foldedTextOf(cells: List<Cell>, span: ExpectedMerge): String {
    val folded = cells.subList(span.from, span.to + 1)
    val texts = folded.map { it.source }
    return texts.joinToString("\n\n")
  }

  @Test
  fun splittingLosesOnlyTheNewlinesAtItsCuts() {
    PropertyRuns.forAll(splitCases()) { case -> assertSplit(case) }
  }

  /**
   * A caret cuts one cell in two and the **original stays the last fragment**, keeping its id and
   * its results (`splitCell`, `actions.tsx:187-320`). A fragment loses the newlines at its own ends
   * and nothing else, so everything that is not a newline survives the cut, in order, and no
   * character is invented.
   */
  private fun assertSplit(case: SplitCase) {
    val cells = case.cells
    val drawn = case.at
    val at = drawn.coerceIn(0, cells.lastIndex)
    val target = cells[at]
    val source = target.source
    val caretAt = case.caret
    val caret = caretAt.coerceIn(0, source.length)
    val state = notebookOf(cells)
    val split = state.withCellSplit(target.id, TextRange(caret), listOf("n0", "n1"))
    val before = snapshotOf(state)
    val after = snapshotOf(split)
    assertSplitShape(before, after, target, at)
    assertSplitText(before, after, at, source)
  }

  private fun assertSplitShape(before: NotebookSnapshot, after: NotebookSnapshot, target: Cell, at: Int) {
    val beforeIds = before.cellIds
    val afterIds = after.cellIds
    assertEquals("one cell was not added", beforeIds.size + 1, afterIds.size)
    assertEquals("the original is not the last fragment", target.id, afterIds[at + 1])
    assertEquals("a fragment lost its kind", target.kind, after.cells[at].kind)
  }

  private fun assertSplitText(before: NotebookSnapshot, after: NotebookSnapshot, at: Int, source: String) {
    val cells = after.cells
    val fragments = cells.subList(at, at + 2)
    val kept = fragments.map { it.source }
    assertEquals("text was lost or invented", withoutNewlines(source), withoutNewlines(kept.joinToString("")))
    assertEquals("the results left the original", before.outputs, after.outputs)
    assertEquals("the count left the original", before.executionCounts, after.executionCounts)
    assertEquals("the run left the original", before.executions, after.executions)
  }

  private fun withoutNewlines(text: String): String = text.filter { it != '\n' }

  @Test
  fun anAskThatEditsNothingRecordsNoHistory() {
    PropertyRuns.forAll(cellsWithAPosition()) { (cells, drawn) ->
      val at = drawn.coerceIn(0, cells.lastIndex)
      val state = notebookOf(cells)
      asksThatEditNothing.forEach { ask -> assertNoHistory(state, cells[at].id, ask) }
    }
  }

  /** A transform that changes nothing records nothing, which is Yjs's rule and [CellUndo]'s. */
  private fun assertNoHistory(state: EditorUiState, cellId: String, ask: CellAction) {
    val asked = state.applyingFrom(cellId, ask)
    assertEquals("$ask changed the document", snapshotOf(state), snapshotOf(asked))
    assertEquals("$ask recorded an entry", state.undoable, asked.undoable)
    assertEquals("$ask cleared the redo stack", state.redoable, asked.redoable)
  }

  @Test
  fun anAskOnACellThatIsGoneEditsNothing() {
    PropertyRuns.forAll(asksOnCells()) { (cells, ask) ->
      val state = notebookOf(cells)
      val asked = state.applyingFrom("gone", ask)
      assertEquals("$ask changed the document", snapshotOf(state), snapshotOf(asked))
      assertEquals("$ask recorded an entry", state.undoable, asked.undoable)
      assertEquals("$ask moved the head", state.selectedCellId, asked.selectedCellId)
    }
  }

  private fun cellsWithAPosition(): Generator<Pair<List<Cell>, Int>> =
    Generator.zipWith(generatedCells(), Generator.integers(0, 5)) { cells, at -> cells to at }

  private fun asksOnCells(): Generator<Pair<List<Cell>, CellAction>> =
    Generator.zipWith(generatedCells(), generatedAsk()) { cells, ask -> cells to ask }

  private fun moveCases(): Generator<MoveCase> {
    val base = cellsWithAPosition().map { (cells, at) -> MoveCase(cells, at, 1, CellMove.UP) }
    val lengthened = Generator.zipWith(base, Generator.integers(1, 4)) { drawn, length -> drawn.copy(length = length) }
    val moves = Generator.sampledFrom(CellMove.entries)
    return Generator.zipWith(lengthened, moves) { drawn, move -> drawn.copy(move = move) }
  }

  private fun deleteCases(): Generator<DeleteCase> {
    val base = cellsWithAPosition().map { (cells, at) -> DeleteCase(cells, at, 1) }
    return Generator.zipWith(base, Generator.integers(1, 6)) { drawn, count -> drawn.copy(count = count) }
  }

  private fun mergeCases(): Generator<MergeCase> {
    val base = cellsWithAPosition().map { (cells, at) -> MergeCase(cells, at, 1, MergeInto.BELOW) }
    val lengthened = Generator.zipWith(base, Generator.integers(1, 4)) { drawn, length -> drawn.copy(length = length) }
    val directions = Generator.sampledFrom(MergeInto.entries)
    return Generator.zipWith(lengthened, directions) { drawn, into -> drawn.copy(into = into) }
  }

  private fun splitCases(): Generator<SplitCase> {
    val base = cellsWithAPosition().map { (cells, at) -> SplitCase(cells, at, 0) }
    return Generator.zipWith(base, Generator.integers(0, 40)) { drawn, caret -> drawn.copy(caret = caret) }
  }

  private fun survivorsOf(cells: List<Cell>, going: List<String>): List<String> {
    val ids = cells.map { it.id }
    return ids.filterNot { it in going }
  }
}

/** One move to try: a notebook, where the run starts, how many cells it spans, and which way. */
private data class MoveCase(val cells: List<Cell>, val at: Int, val length: Int, val move: CellMove)

/** One delete to try: a notebook, where the run starts, and how many cells it names. */
private data class DeleteCase(val cells: List<Cell>, val at: Int, val count: Int)

/** One merge to try: a notebook, where the run starts, how many it spans, and which way it reaches. */
private data class MergeCase(val cells: List<Cell>, val at: Int, val length: Int, val into: MergeInto)

/** One split to try: a notebook, the cell to cut, and where the caret sits in it. */
private data class SplitCase(val cells: List<Cell>, val at: Int, val caret: Int)

/** The span a merge folds, and the cell of it that decides what comes out. */
private data class ExpectedMerge(val from: Int, val to: Int, val primary: Int)
