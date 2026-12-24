package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.Cell

/**
 * What a cell's header shows: the cell, where its run got to, and whether it can offer the inspect
 * rows - the six values [CellHeader] draws from, as one.
 *
 * As six separate arguments the caller, not the header, decided which of them a header even reads,
 * and a signature that long is a design fact rather than a formatting one. It holds **values only**,
 * and the header's four acts stay parameters of [CellHeader]: a holder rebuilt at each call site
 * that also carried lambdas would compare unequal every time and defeat the skipping this type
 * exists to keep (ADR-0239). Being `@Immutable` over values, two calls built from one reading
 * compare equal, so a cell that recomposes without changing this header's reading does not
 * recompose the header.
 *
 * ```
 * CellHeader(CellHeaderState(cell = cell, execution = run), onRun = viewModel::runCell)
 * ```
 */
@Immutable
internal data class CellHeaderState(
  val cell: Cell,
  val executionCount: Int? = null,
  val execution: CellExecution? = null,
  val canPaste: Boolean = false,
  /** The tick this cell shows while a run is being marked, or null when none is - see [CellMark]. */
  val mark: CellMark? = null,
  /** Whether a session can answer the inspect rows - passed to [CellActions] untouched. */
  val inspection: Boolean = false,
)
