package com.jupydroid.app

import androidx.compose.runtime.Immutable
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts

/**
 * The readings the shell's side pane draws: the panel showing, the Space's ports and the documents and
 * their structure the panels read. The acts are [ShellSidePaneAsks], so each side of the pane compares
 * equal across the shell's recompositions (ADR-0241, ADR-0246).
 *
 * ```
 * ShellSidePane(
 *   setup = ShellSidePaneSetup(showingPanel, onePanePanel, twoPane, container, ports, …),
 *   asks = ShellSidePaneAsks(onChoosePanel = { panel -> chrome.onChoosePanel(panel) }, …),
 * )
 * ```
 */
@Immutable
data class ShellSidePaneSetup(
  /**
   * The panel to draw, `null` being the collapsed side area - which only a two-pane window has, since
   * collapsing the one thing on screen is not a state.
   */
  val showingPanel: ShownPanel?,
  /**
   * The panel the bottom bar marks, or More's rail for a contributed one. Read only where [twoPane] is
   * false, since beside two panes the rail is the activity bar and this pane is only half the shell.
   */
  val onePanePanel: ShownPanel,
  /**
   * Whether a document area sits beside this pane. **A parameter, never measured here**: whether a
   * document sits beside the pane is the caller's fact, not the window's - a collapsed area draws one
   * pane on a window that measures two (`PaneDirective.kt`'s `forcedToOnePane`). It decides two things -
   * whether a bar is drawn under the panel, and whether there is a document for the side bar's own
   * border to separate this pane from.
   */
  val twoPane: Boolean,
  val appContainer: AppContainer,
  /**
   * The entered Space's files - what the explorer lists, search walks and Recents remembers. Handed in
   * rather than looked up here, so the pane cannot bind to a Space other than the one the navigation
   * entered.
   */
  val spacePorts: EnteredSpacePorts,
  /** The open document's headings, which the table of contents draws. See [OpenDocumentOutline]. */
  val outline: OpenDocumentOutline,
  /** The open notebook's stopped call stack - [SidePanel.DEBUGGER]'s own content; see [OpenDebugStack]. */
  val debugStack: OpenDebugStack,
  /** The open notebook's cells, handed to a contributed panel in its [SidePanelHost]; see [OpenNotebookCells]. */
  val notebookCells: OpenNotebookCells,
  val openDocuments: OpenDocuments,
  /** The path of the document beside the browser, marked in the browser's rows; null at one pane. */
  val openDocumentPath: String?,
  /**
   * `labShell.widgets('main')` for [SidePanel.RUNNING]'s Open Tabs section, in the strip's own opening
   * order. Built by the caller rather than read here, because the back stack it comes from is the
   * navigation's, not this pane's.
   */
  val openTabs: List<RunningTab>,
  /** Whether any open document owes a write, for Open Tabs' Save All. */
  val saveAllEnabled: Boolean,
  /** The directory the browser is asked to show, once; null when nothing is asked. */
  val browseRequest: String?,
  /**
   * The directory the explorer last reported, which a contributed panel reads as jupyterlab-git reads
   * the file browser's path (`SidePanelHost`).
   */
  val browsedDirectory: String,
)
