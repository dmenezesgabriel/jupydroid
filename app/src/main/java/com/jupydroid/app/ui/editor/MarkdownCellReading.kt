package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier

/**
 * What one markdown cell shows: the source behind it, which of its two states it is in, the number
 * its heading carries, the frame it is drawn in, and what its editor is told.
 *
 * The cell and its editor are two readings rather than one, which is why [field] is a holder of its
 * own: a rendered cell shows prose and has no editor at all, so the values only the editor reads
 * belong to the editor (see [CellFieldReading]).
 *
 * **The frame is here rather than as an argument**, and the reason is the parameter budget: this
 * cell is drawn with its text state, its reading, the symbol row's input and two acts, and a sixth
 * argument would put the declaration back over the five detekt allows (ADR-0239). A `Modifier` is
 * immutable, so the holder's promise to carry only values holds - two readings over one cell
 * compare equal and the cell is skipped.
 *
 * ```
 * MarkdownCell(state, MarkdownCellReading(source, rendered = true), onEditRequested, onSourceEdited)
 * ```
 */
@Immutable
internal data class MarkdownCellReading(
  /** The cell's source in the model, which the rendered branch parses and the editor is seeded from. */
  val source: String,
  /**
   * Whether the prose is showing rather than the field that writes it. **Not the same question as
   * [CellFieldReading.editing]**, and deliberately so - see [MarkdownCell]'s own note.
   */
  val rendered: Boolean,
  /**
   * `toc:display-numbering`'s answer for this cell's heading, or `""`. **In the document** and not
   * only in the panel, which is what that command's own label promises - the reference writes it
   * into the rendered heading too (`packages/notebook/src/toc.ts:733-748`).
   */
  val headingPrefix: String = "",
  /** The frame the cell is drawn in, reaching whichever of its two bodies is chosen. */
  val frame: Modifier = Modifier,
  /** What the field that writes this cell is told - the rendered branch reads none of it. */
  val field: CellFieldReading = CellFieldReading(),
)
