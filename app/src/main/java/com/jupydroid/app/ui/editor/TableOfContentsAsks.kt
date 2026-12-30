package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What one table-of-contents surface asks of its caller: its two acts, as one value.
 *
 * [TableOfContentsPanel] took two acts beside its readings. They travel as this value, separate
 * from [TableOfContentsReading] because a heading is a value while an act is a call on the caller
 * (ADR-0245, ADR-0246).
 *
 * ```
 * TableOfContentsPanel(reading = …, asks = TableOfContentsAsks(onHeadingSelected = { … }, onDismiss = { … }))
 * ```
 */
@Immutable
data class TableOfContentsAsks(
  /** `toc:jump-to-heading` - the cell id the picked row names. */
  val onHeadingSelected: (String) -> Unit,
  /** Closes the surface, after a pick has already jumped to its row. */
  val onDismiss: () -> Unit,
)
