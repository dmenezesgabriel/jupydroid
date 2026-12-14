package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What one table-of-contents surface draws: the four readings [TableOfContentsPanel] is told, as
 * one value.
 *
 * [TableOfContentsPanel] took six parameters - these four and its two acts - and the readings are
 * one value so two reads of the same surface compare equal and Compose skips it (ADR-0239). The
 * acts travel as [TableOfContentsAsks].
 *
 * ```
 * TableOfContentsPanel(reading = TableOfContentsReading(expanded = true, headings = listOf(…)), asks = …)
 * ```
 */
@Immutable
data class TableOfContentsReading(
  /** Whether the surface renders at all. */
  val expanded: Boolean,
  /** The headings the notebook has, in document order. */
  val headings: List<TocHeading>,
  /** `toc:display-numbering` / `toc:display-h1-numbering` - see [tocPrefixes]. */
  val numbering: TocNumbering = TocNumbering(),
  /** Which surface the window has room for - a menu or a bottom sheet. */
  val presentation: CellActionPresentation = CellActionPresentation.SHEET,
)
