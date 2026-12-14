package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Cell

/**
 * What a cell's actions are read from: the cell the rows act on, what they may offer, and what one
 * row would act on.
 *
 * One value rather than five parameters, on [CellHeaderState]'s rule (ADR-0239). The menu, the sheet
 * and the accessibility context menu are built from one list ([cellActionItems], and
 * [contextActionItems] over it), and each used to be told the same five values separately - so the
 * set travelled through three signatures plus the builder's own. **Values only**: every surface
 * keeps its acts as parameters, because a holder carrying lambdas built at each call site would
 * compare unequal and defeat the skipping this type exists to keep.
 *
 * ```
 * CellActions(state = CellActionState(cell = cell, canPaste = false), expanded = open, …)
 * ```
 */
@Immutable
internal data class CellActionState(
  val cell: Cell,
  /** Something is on the clipboard, so the paste rows are worth offering - see [clipboardItems]. */
  val canPaste: Boolean = false,
  /**
   * A run of cells is already marked, so the row that starts one makes no sense - see
   * [selectingItems].
   */
  val selecting: Boolean = false,
  /**
   * How many cells a row will act on, which is what pluralises the labels - see [rowLabel].
   *
   * Not always one: [SelectionTopBar]'s overflow offers the same list over a marked run, and a
   * context menu on a cell inside that run has to say so or TalkBack offers "Delete" and deletes
   * three.
   */
  val count: Int = 1,
  /** Whether a session is there to answer the inspect rows - see [cellActionItems]'s own rule. */
  val inspection: Boolean = false,
)
