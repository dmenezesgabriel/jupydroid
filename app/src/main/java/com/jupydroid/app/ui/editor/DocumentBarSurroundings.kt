package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What the screen hands the notebook's top bars: the seven things no bar can derive for itself.
 *
 * [EditorTopBars] decides which of three bars is up, and everything that decision needs beyond the
 * notebook's own state is here - the outline it lists, the two side panels its commands activate, a
 * heading jump, a folder browse and how far the document has been read. Seven parameters was over
 * the count, and they are one thing: what the shell offers this document's chrome (ADR-0239).
 *
 * Its acts are the screen's own parameters, so the value compares equal across a recomposition of
 * anything else - **except [onHeadingSelected]**, which [EditorScreen] rebuilds on every
 * recomposition because it closes over the list it scrolls. That one is read through
 * `rememberUpdatedState` rather than keyed, so the bar it reaches is still skipped (ADR-0240).
 *
 * ```
 * EditorTopBars(state, viewModel, DocumentBarSurroundings(tableOfContentsHeadings = headings))
 * ```
 */
@Immutable
internal data class DocumentBarSurroundings(
  /** `toc:show-panel`'s content - every heading in the notebook, derived once by [EditorScreen]. */
  val tableOfContentsHeadings: List<TocHeading> = emptyList(),
  /** How the overlay numbers what it lists - see [NotebookActionsMenu]. */
  val tocNumbering: TocNumbering = TocNumbering(),
  /** See [DocumentBarReading.collapsibleRegion] - [EditorScreen] owns the list it is read from. */
  val collapsibleRegion: Float = 0f,
  /**
   * `toc:show-panel` where the shell has a side area; null where it has none, which is what puts
   * the overlay up instead. See [DocumentBarActs.onShowTableOfContentsPanel].
   */
  val onShowTableOfContents: (() -> Unit)? = null,
  /** The same rule for the debugger's side panel - see [DocumentBarActs.onShowDebuggerPanel]. */
  val onShowDebugger: (() -> Unit)? = null,
  /** A heading was chosen: reveal and scroll to its cell. See [jumpToHeadingIn]. */
  val onHeadingSelected: (String) -> Unit = {},
  /** A breadcrumb segment was tapped: browse that folder. See [DocumentBarActs.onGoToFolder]. */
  val onGoToFolder: (String) -> Unit = {},
)
