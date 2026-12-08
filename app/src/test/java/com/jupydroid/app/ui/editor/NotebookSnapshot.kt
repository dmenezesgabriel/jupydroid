package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellOutput

/**
 * A notebook as a save would see it: its cells and the live results the maps beside them hold.
 *
 * This is the projection a cell operation can change - the four fields [NotebookRevision] restores
 * and no more. `dirty`, the selection, the mode, the clipboard and the source revisions are not the
 * document, so two of these compare what a reader of the file would see rather than which private
 * field happened to move (ADR-0211).
 *
 * ```
 * assertEquals(before, snapshotOf(state.undoneCellOperation()))
 * ```
 */
internal data class NotebookSnapshot(
  val cells: List<Cell>,
  val outputs: Map<String, List<CellOutput>>,
  val executionCounts: Map<String, Int>,
  val executions: Map<String, CellExecution>,
) {
  /** The cells' ids, in document order. */
  val cellIds: List<String>
    get() = cells.map { it.id }

  /** Each cell's text, by id. */
  val sources: Map<String, String>
    get() = cells.associate { it.id to it.source }

  /**
   * Every cell id the three result maps mention.
   *
   * A key naming no cell is the shape "a deleted cell keeps a run for ever" takes, which is why
   * every suite here asserts this stays inside [cellIds].
   */
  val resultKeys: Set<String>
    get() = outputs.keys + executionCounts.keys + executions.keys

  /** [this] with one cell's text replaced, which is what typing does and what an undo must keep. */
  fun withSource(cellId: String, source: String): NotebookSnapshot = copy(
    cells = cells.map { cell -> cell.takeUnless { it.id == cellId } ?: cell.copy(source = source) },
  )
}

/** The snapshot [state] holds; see [NotebookSnapshot]. */
internal fun snapshotOf(state: EditorUiState): NotebookSnapshot = NotebookSnapshot(
  cells = state.cells,
  outputs = state.outputs,
  executionCounts = state.executionCounts,
  executions = state.executions,
)
