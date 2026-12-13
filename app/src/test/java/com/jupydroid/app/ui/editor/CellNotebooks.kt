package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution

/**
 * The notebooks and the asks the cell-editing suites draw from, in one home.
 *
 * Ids are `c0`, `c1`, ... and distinct by construction: a notebook is keyed by id, and a generator
 * that could repeat one would generate a document no caller can reach.
 *
 * What it does **not** generate is a collapsed heading. A collapse is a view state that
 * `CellOperation.operandOf` reads to widen a run into a section, so a generator that produced one
 * would make the section rule's defects look like the transforms'; that rule is
 * `CellOperationTest`'s to pin, and the transforms' own properties stay aimed at the classes the
 * history names (ADR-0211).
 */

/**
 * The three-cell notebook with [marked] the run and its head on the last one named.
 *
 * ```
 * markedRun("a", "b").applying(CellAction.Delete)
 * ```
 */
internal fun markedRun(vararg marked: String) = EditorUiState(
  cells = listOf("a", "b", "c").map { Cell(it, CellKind.CODE, "source of $it") },
  loaded = true,
).withSelectionStartedAt(marked.first()).withSelectionExtendedTo(marked.last())

/** One notebook a person could have open: one to six cells, mixed kinds, some with a run's results. */
internal fun generatedCells(): Generator<List<Cell>> = Generator.listsOf(IntDistribution.uniform(1, 6), generatedSeed())
  .map { seeds -> seeds.mapIndexed { at, seed -> seed.cellAt(at) } }

/**
 * One cell's worth of text, shaped like what a cell holds: prose, code, blank lines, indentation,
 * unicode - and, beside the fixed shapes, an arbitrary string so a cut lands anywhere in one.
 */
internal fun generatedSource(): Generator<String> = Generator.frequency(
  3,
  Generator.sampledFrom(SOURCES),
  2,
  Generator.stringsOf(IntDistribution.uniform(0, 12), Generator.charsFrom("ab \n\tü#=()")),
)

/**
 * Every ask a cell's menu carries, drawn uniformly.
 *
 * The parameterised entries are fixed here and both directions of every one is in the list, so a
 * mixed notebook meets each rule; the parameters themselves are the value properties' question,
 * where a kind, a heading level and a caret are enumerated.
 */
internal fun generatedAsk(): Generator<CellAction> = Generator.sampledFrom(ASKS)

/**
 * The asks that edit no document at all - the surface answers them, or they fill the clipboard.
 *
 * What they have in common is the rule [CellEdits] states once: a transform that changes nothing
 * records nothing, so none of these may leave an undo entry.
 */
internal val asksThatEditNothing: List<CellAction> = listOf(
  CellAction.Copy,
  CellAction.ChooseHeadingLevel,
  CellAction.SymbolInfo,
  CellAction.FormatCell,
  CellAction.RenameSymbol,
)

/**
 * The state a notebook opens in: cells as the file holds them, the head on the first, and each
 * cell's results folded back into the maps beside them.
 *
 * Built here rather than through `Notebook.toEditorUiState` so a suite can say what the opening is
 * without a domain notebook around it - the maps are seeded the same way that function seeds them.
 */
internal fun notebookOf(cells: List<Cell>): EditorUiState {
  val head = cells.first()
  val ran = cells.filter { it.executionCount != null }
  return EditorUiState(
    cells = cells,
    loaded = true,
    selectedCellId = head.id,
    outputs = outputsOf(cells),
    executionCounts = ran.associate { cell -> cell.id to requireNotNull(cell.executionCount) },
    executions = ran.associate { cell -> cell.id to CellExecution(ExecutionStatus.STOPPED_OK) },
  )
}

/** What one generated cell is made of, before it has an id. */
private data class CellSeed(val kind: CellKind, val source: String, val withResults: Boolean = false)

private fun generatedSeed(): Generator<CellSeed> =
  Generator.zipWith(generatedKind(), generatedSource()) { kind, source -> CellSeed(kind, source) }
    .flatMap { seed -> Generator.booleans().map { results -> seed.copy(withResults = results) } }

private fun generatedKind(): Generator<CellKind> = Generator.sampledFrom(CellKind.entries)

/** A cell that carries a run's output and count, which only a code cell can. */
private fun CellSeed.cellAt(index: Int): Cell {
  val id = "c$index"
  val ran = withResults && kind == CellKind.CODE
  if (!ran) return Cell(id = id, kind = kind, source = source)
  return Cell(
    id = id,
    kind = kind,
    source = source,
    outputs = listOf(CellOutput.Stream(StreamName.STDOUT, "result of $id")),
    executionCount = index + 1,
  )
}

private fun outputsOf(cells: List<Cell>): Map<String, List<CellOutput>> {
  val carrying = cells.filter { it.carriesOutputs() }
  return carrying.associate { it.id to it.outputs }
}

private fun Cell.carriesOutputs(): Boolean = outputs.isNotEmpty()

private val SOURCES = listOf(
  "",
  "a",
  "one\ntwo",
  "  indented",
  "üñî",
  "\n\n",
  "x = 1\nif x:\n    y = 2",
  "# a heading",
)

private val ASKS: List<CellAction> = listOf(
  CellAction.Insert(CellKind.CODE),
  CellAction.Insert(CellKind.MARKDOWN),
  CellAction.InsertAbove(CellKind.CODE),
  CellAction.InsertAbove(CellKind.RAW),
  CellAction.ChangeKind(CellKind.CODE),
  CellAction.ChangeKind(CellKind.MARKDOWN),
  CellAction.ChangeToHeading(1),
  CellAction.ChangeToHeading(3),
  CellAction.InsertHeading(SectionReach.ABOVE),
  CellAction.InsertHeading(SectionReach.BELOW),
  CellAction.Merge(MergeInto.ABOVE),
  CellAction.Merge(MergeInto.BELOW),
  CellAction.Split,
  CellAction.Move(CellMove.UP),
  CellAction.Move(CellMove.DOWN),
  CellAction.Copy,
  CellAction.Cut,
  CellAction.Paste,
  CellAction.Duplicate,
  CellAction.Delete,
  CellAction.ClearOutputs,
  CellAction.ToggleSourceHidden,
  CellAction.ToggleOutputsHidden,
  CellAction.ToggleHeadingCollapse,
  CellAction.ToggleOutputsScrolled,
  CellAction.StartSelecting,
  CellAction.ChooseHeadingLevel,
  CellAction.SymbolInfo,
  CellAction.GoToDefinition,
  CellAction.FormatCell,
  CellAction.RenameSymbol,
  CellAction.RenameTo("renamed"),
)

/** A markdown cell holding [source] - the heading suites' own cell. */
internal fun md(id: String, source: String) = Cell(id, CellKind.MARKDOWN, source)

/** A code cell that prints - the heading suites' own filler. */
internal fun code(id: String) = Cell(id, CellKind.CODE, "print(1)")

/**
 * The notebook the heading section rules are stated on: two chapters, a part inside the first, and
 * a code cell under each.
 *
 * ```
 * h1  # Chapter
 * a   code
 * h2  ## Part
 * b   code
 * h1b # Next chapter
 * c   code
 * ```
 */
internal val notebook = EditorUiState(
  cells = listOf(
    md("h1", "# Chapter"),
    code("a"),
    md("h2", "## Part"),
    code("b"),
    md("h1b", "# Next chapter"),
    code("c"),
  ),
  loaded = true,
)
