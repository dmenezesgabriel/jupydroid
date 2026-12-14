package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.KernelInputRequest

/**
 * What a cell's output area draws: the outputs themselves, how far they are folded, what the find
 * bar found in them, and what the run is waiting on.
 *
 * One value rather than five parameters on the rule [CellHeaderState] records: these travel
 * together, and **values only** - [CellOutputs]' two acts stay parameters, since a holder carrying
 * lambdas rebuilt at each call site would compare unequal and defeat the skipping
 * (ADR-0239).
 */
@Immutable
internal data class CellOutputsState(
  val outputs: List<CellOutput> = emptyList(),
  /** `notebook:toggle-outputs-hidden` - the fold the collapsed preview stands in for. */
  val hidden: Boolean = false,
  /** `notebook:toggle-output-scrolling` - see [scrolledOutputsHeight]. */
  val scrolled: Boolean = false,
  /** One entry per rendered output, or empty - see [outputSearchHighlightsOf]. */
  val search: List<CellSearchHighlight> = emptyList(),
  /** What the run is blocked on, drawn after the outputs as a field - see [InputPromptField]. */
  val inputRequest: KernelInputRequest? = null,
)
