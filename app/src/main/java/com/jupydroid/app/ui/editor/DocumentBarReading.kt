package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CellKind

/**
 * What the notebook's document bar draws: the nine readings it is told, as one value.
 *
 * [EditorTopBar] was told twenty-two things - these nine, the twelve acts in [DocumentBarActs] and
 * the kernel indicator's slot - and the nine are one thing: one document's own state. Values only,
 * so two readings built from one document compare equal and a bar whose notebook has not changed is
 * skipped ([CellHeaderState]'s rule, ADR-0239). [EditorTopBars] builds it from the state it holds,
 * beside the acts it remembers.
 *
 * ```
 * EditorTopBar(reading = DocumentBarReading(canUndo = true, activeCellKind = CellKind.CODE), acts = …)
 * ```
 */
@Immutable
data class DocumentBarReading(
  /** Whether there is a cell operation to take back; the button is shown either way, see [EditorTopBar]. */
  val canUndo: Boolean = false,
  val canRedo: Boolean = false,
  /**
   * What the active cell is, for the control that names it - see [CellTypeControl]. Null on a
   * notebook with no active cell, which draws nothing rather than a control about nothing.
   */
  val activeCellKind: CellKind? = null,
  /**
   * Whether this bar has the room to carry [activeCellKind] itself - [labelsFitOnActionRow].
   *
   * Passed in rather than read inside the bar, so a test states the branch it means for this row
   * alone - a `ForcedSize` would put the whole scene on a compact window, while the question is
   * whether *this* bar has the room. The same seam [EditorScreen] already crosses for the side area.
   */
  val cellTypeOnBar: Boolean = false,
  /** `toc:show-panel`'s content - every heading in the notebook; see [NotebookActionsMenu]. */
  val tableOfContentsHeadings: List<TocHeading> = emptyList(),
  /** How the overlay numbers what it lists - see [NotebookActionsMenu]. */
  val tocNumbering: TocNumbering = TocNumbering(),
  /** `notebook:export-to-format` - what its picker is doing; see [NotebookActionsMenu]. */
  val exportState: ExportState = ExportState(),
  /**
   * How far the breadcrumb's row has slid away as the notebook is read - see
   * [collapsibleRegionFraction]. `0f` at the top of the document, `1f` once the row is gone.
   */
  val collapsibleRegion: Float = 0f,
  /**
   * Where the document lives, root first - `ancestorCrumbsFor`. **Empty draws no row at all**,
   * which is what a notebook at the workspace root gets.
   */
  val crumbs: List<Pair<String, String>> = emptyList(),
)
