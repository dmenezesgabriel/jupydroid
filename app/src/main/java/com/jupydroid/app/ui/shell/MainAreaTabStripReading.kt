package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocuments
import com.jupydroid.extension.api.DocumentContribution

/**
 * What one tab strip draws: its stack, its open documents and its live labels, as one value.
 *
 * [MainAreaTabStrip] took sixteen parameters - these seven readings and nine acts - and the
 * readings are one value so two reads of the same strip compare equal and Compose skips it
 * (ADR-0239). The acts travel as [MainAreaTabStripAsks].
 *
 * ```
 * MainAreaTabStrip(reading = MainAreaTabStripReading(tabs = tabs, twoPane = twoPane, …), asks = …)
 * ```
 */
@Immutable
data class MainAreaTabStripReading(
  /** The navigation stack the strip activates and closes from. */
  val backStack: MutableList<NavKey>,
  /** The open-document registry every tab looks its document up in. */
  val openDocuments: OpenDocuments,
  /**
   * The live path per key - a screen writes a move there, and the strip's own rename writes it
   * too so the tab shows the new path.
   */
  val liveDocumentPaths: Map<NavKey, String>,
  /** Live labels a screen reports while alive, ahead of the key's static one - today the terminal. */
  val liveTabTitles: Map<NavKey, String>,
  /** The strip's opening order, not the stack's. */
  val tabs: List<NavKey>,
  /** Whether a browser is drawn beside the document, which decides the one-pane Up affordance. */
  val twoPane: Boolean,
  /** What an extension's tab is drawn with, for its glyph - see [tabIcon]. */
  val documentContributions: List<DocumentContribution>,
)
