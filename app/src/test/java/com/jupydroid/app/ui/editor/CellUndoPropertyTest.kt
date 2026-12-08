package com.jupydroid.app.ui.editor

import androidx.compose.ui.text.TextRange
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import com.jupydroid.app.property.StatefulRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.ImperativeCommand
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The document's cell history over the class of command sequences a notebook can meet, rather than
 * the one sequence a report carried (ADR-0211, ADR-0213).
 *
 * [CellHistory] keeps its own copy of the document and its own stack of `(before, after, rewrote)`
 * snapshots, taken from the state the app handed back. It never reads [NotebookRevision],
 * `sourceRevisions` or the app's stacks, and it never predicts what a transform does - that is
 * `CellEditsPropertyTest`'s job. What it knows is the rule a person would state: **an undo puts the
 * notebook back the way it was when the command ran, except the text typed since into cells that
 * command did not touch**, and a redo replays the command.
 *
 * The opening notebook is fixed and small on purpose: variety comes from the commands (`Type`
 * supplies arbitrary text and `Apply` inserts, cuts and folds cells), so a counterexample shrinks to
 * something a reader can follow. The sequence is bounded by [COMMANDS] per run, and every step
 * asserts before the next one runs.
 */
class CellUndoPropertyTest {
  @Test
  fun anUndoRestoresTheNotebookTheCommandStartedFromAndKeepsWhatWasTypedSince() {
    StatefulRuns.scenarios {
      val world = CellHistory(TYPING_STEPS)
      ImperativeCommand { environment -> world.run(environment) }
    }
  }

  @Test
  fun aRedoReplaysTheCommandAndANewCommandStartsTheHistoryAgain() {
    StatefulRuns.scenarios {
      val world = CellHistory(REDO_STEPS)
      ImperativeCommand { environment -> world.run(environment) }
    }
  }

  private companion object {
    /** Typing is the step this alphabet exists for: it is the one history an undo must not eat. */
    val TYPING_STEPS = listOf(StepKind.APPLY, StepKind.UNDO, StepKind.TYPE, StepKind.MARK)

    /** The mirror: every command is one that can be taken back and then replayed. */
    val REDO_STEPS = listOf(StepKind.APPLY, StepKind.UNDO, StepKind.REDO, StepKind.MARK)
  }
}

/** One thing that can happen to a notebook, one at a time. */
private enum class StepKind { APPLY, UNDO, REDO, TYPE, MARK }

/**
 * The notebook as the history remembers it: the documents either side of one command, and the
 * cells that command rewrote while leaving them in the notebook.
 *
 * `rewrote` is derived by comparing the two snapshots the world took, so it says what the command
 * *did* rather than what it was asked for - a split rewrites the cell it cuts, a move rewrites
 * nothing.
 */
private data class CellOperation(val before: NotebookSnapshot, val after: NotebookSnapshot, val rewrote: Set<String>) {
  fun undoFrom(current: NotebookSnapshot): NotebookSnapshot = restored(before, current)

  fun redoFrom(current: NotebookSnapshot): NotebookSnapshot = restored(after, current)

  private fun restored(record: NotebookSnapshot, current: NotebookSnapshot): NotebookSnapshot {
    val liveSources = current.sources - rewrote
    val recorded = record.cells
    val cells = recorded.map { cell -> liveSources[cell.id]?.let { text -> cell.copy(source = text) } ?: cell }
    return record.copy(cells = cells)
  }
}

/**
 * The history of one notebook, and the model of what an undo or a redo must leave behind.
 *
 * Every step ends in [assertInvariants], so the whole run is checked rather than its last step:
 * the document is the model's, the stacks are the model's, no result key names a cell that is gone,
 * and the head names a cell.
 */
private class CellHistory(private val kinds: List<StepKind>) {
  private var state = notebookOf(OPENING)
  private var live = snapshotOf(state)
  private val undoEntries = mutableListOf<CellOperation>()
  private val redoEntries = mutableListOf<CellOperation>()

  fun run(environment: ImperativeCommand.Environment) {
    environment.executeCommands(IntDistribution.uniform(0, COMMANDS), commands())
  }

  private fun commands(): Generator<ImperativeCommand> = Generator.anyOf(kinds.map { kind -> commandOf(kind) })

  private fun commandOf(kind: StepKind): Generator<ImperativeCommand> = when (kind) {
    StepKind.APPLY -> applying()
    StepKind.UNDO -> Generator.constant(ImperativeCommand { undo() })
    StepKind.REDO -> Generator.constant(ImperativeCommand { redo() })
    StepKind.TYPE -> typing()
    StepKind.MARK -> marking()
  }

  private fun applying(): Generator<ImperativeCommand> {
    val asked = Generator.zipWith(generatedAsk(), Generator.integers(0, 9)) { ask, at -> ask to at }
    return Generator.zipWith(asked, Generator.integers(0, 40)) { (ask, at), caret ->
      ImperativeCommand { apply(ask, at, caret) }
    }
  }

  private fun typing(): Generator<ImperativeCommand> =
    Generator.zipWith(Generator.integers(0, 9), generatedSource()) { at, text ->
      ImperativeCommand { type(at, text) }
    }

  private fun marking(): Generator<ImperativeCommand> =
    Generator.zipWith(Generator.integers(0, 9), Generator.integers(0, 9)) { from, to ->
      ImperativeCommand { mark(from, to) }
    }

  private fun apply(action: CellAction, at: Int, caret: Int) {
    val target = targetOf(action, at)
    val source = target.source
    val editor = CellEditorText(source, TextRange(caret.coerceIn(0, source.length)))
    val applied = state.applyingFrom(target.id, action, editor)
    val after = snapshotOf(applied)
    state = applied
    record(live, after)
    live = after
    assertInvariants("$action asked at $at")
  }

  /**
   * Which cell an ask means. A split is the one action that reads the editor, and the app cuts the
   * **head's** field, so the world asks for it from the head - the cell a person is typing in -
   * rather than from a cell that is merely inside the marked run.
   */
  private fun targetOf(action: CellAction, at: Int): Cell {
    val cells = state.cells
    if (action != CellAction.Split) return cells[at % cells.size]
    val head = state.selectedCellId ?: error("the world's head is null")
    return cells.first { it.id == head }
  }

  private fun record(before: NotebookSnapshot, after: NotebookSnapshot) {
    if (before == after) return
    undoEntries.add(CellOperation(before, after, rewrittenBetween(before, after)))
    redoEntries.clear()
  }

  private fun undo() {
    val entry = undoEntries.removeLastOrNull()
    if (entry == null) {
      assertInvariants("an undo with nothing recorded")
      return
    }
    val expected = entry.undoFrom(live)
    state = state.undoneCellOperation()
    redoEntries.add(entry)
    live = expected
    assertInvariants("an undo")
  }

  private fun redo() {
    val entry = redoEntries.removeLastOrNull()
    if (entry == null) {
      assertInvariants("a redo with nothing taken back")
      return
    }
    val expected = entry.redoFrom(live)
    state = state.redoneCellOperation()
    undoEntries.add(entry)
    live = expected
    assertInvariants("a redo")
  }

  private fun type(at: Int, text: String) {
    val cells = state.cells
    val target = cells[at % cells.size]
    state = state.withSource(target.id, text)
    live = live.withSource(target.id, text)
    assertInvariants("typing at $at")
  }

  private fun mark(from: Int, to: Int) {
    val cells = state.cells
    val first = cells[from % cells.size]
    val second = cells[to % cells.size]
    val started = state.withSelectionStartedAt(first.id)
    state = started.withSelectionExtendedTo(second.id)
    assertInvariants("a mark from $from to $to")
  }

  private fun assertInvariants(what: String) {
    val document = snapshotOf(state)
    assertEquals("$what: the document", live, document)
    val undoable = state.undoable
    assertEquals("$what: the undo entries", undoEntries.size, undoable.size)
    val redoable = state.redoable
    assertEquals("$what: the redo entries", redoEntries.size, redoable.size)
    val cells = document.cells
    assertTrue("$what: the notebook has no cell", cells.isNotEmpty())
    val keys = document.resultKeys
    assertTrue("$what: a result key names no cell", keys.all { it in document.cellIds })
    val head = state.selectedCellId
    assertTrue("$what: the head names no cell", head == null || head in document.cellIds)
  }
}

/** The cells whose source [after] changed while leaving them in the notebook. */
private fun rewrittenBetween(before: NotebookSnapshot, after: NotebookSnapshot): Set<String> {
  val was = before.sources
  val cells = after.cells
  val rewritten = cells.filter { cell -> was[cell.id]?.let { previous -> previous != cell.source } ?: false }
  val ids = rewritten.map { it.id }
  return ids.toSet()
}

/**
 * The notebook every run starts from: a code cell with a result, a heading, and a cell nobody has
 * run - the three shapes an undo has to tell apart.
 */
private val OPENING: List<Cell> = listOf(
  Cell(
    id = "a",
    kind = CellKind.CODE,
    source = "alpha = 1",
    outputs = listOf(CellOutput.Stream(StreamName.STDOUT, "1")),
    executionCount = 3,
  ),
  Cell(id = "b", kind = CellKind.MARKDOWN, source = "# a heading"),
  Cell(id = "c", kind = CellKind.CODE, source = "print(alpha)"),
)

private const val COMMANDS = 24
