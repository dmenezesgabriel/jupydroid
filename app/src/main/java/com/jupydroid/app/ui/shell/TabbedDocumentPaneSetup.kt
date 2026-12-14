package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.domain.port.DocumentCheckpoints
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.extension.api.DocumentContribution

/**
 * What one tabbed document pane is built from: the stack, the open documents, the tab order and
 * the workspace collaborators, as one value.
 *
 * [TabbedDocumentPane] took fifteen parameters - these ten readings, four acts and its content
 * slot - and the readings are one value so two reads of the same pane compare equal and Compose
 * skips it (ADR-0239, ADR-0241). The acts travel as [TabbedDocumentPaneAsks].
 *
 * ```
 * TabbedDocumentPane(setup = TabbedDocumentPaneSetup(tabs = tabs, twoPane = twoPane, …), …)
 * ```
 */
@Immutable
data class TabbedDocumentPaneSetup(
  /** The navigation stack the strip activates and closes from. */
  val backStack: MutableList<NavKey>,
  /** The open-document registry every tab looks its document up in. */
  val openDocuments: OpenDocuments,
  /**
   * The live path per key - beside the stack because a key keeps the path it opened under while
   * the screens write their live path into it on every move, and the strip's own rename writes it
   * too.
   */
  val openDocumentPaths: MutableMap<NavKey, String>,
  /** The strip's opening order, not the stack's. */
  val tabs: List<NavKey>,
  /**
   * A label a screen reports while it is alive, ahead of the key's static one - today the
   * terminal's OSC title. Nothing a document tab reports: its live label already comes from the
   * document's own path.
   */
  val liveTabTitles: Map<NavKey, String>,
  /** What the strip's Save As writes through. */
  val workspaceRepository: WorkspaceRepository,
  /** What the tab's Rename…, Duplicate and Delete… act through. */
  val workspaceFiles: WorkspaceFiles,
  /**
   * Whether a browser is drawn beside the document, which decides one thing: whether the strip
   * leads with the Up affordance.
   */
  val twoPane: Boolean = true,
  /** Where a document's checkpoint is made by the strip's Save and a Save As, and reverted to. */
  val documentCheckpoints: DocumentCheckpoints,
  /** What an extension's tab is drawn with, for its glyph - see [tabIcon]. */
  val documentContributions: List<DocumentContribution> = emptyList(),
)
