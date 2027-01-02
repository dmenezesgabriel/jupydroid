package com.jupydroid.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.ui.editor.NotebookExecutions
import com.jupydroid.app.ui.launcher.LaunchedDocument
import com.jupydroid.extension.api.SidePanelHost
import com.jupydroid.extension.api.SpaceHarnessInstallerOpener

/**
 * One destination's view of the composition root: the entered Space, its ports and the stack the
 * destinations are pushed on. A holder rather than a parameter list because a destination reads a
 * subset of the same three facts, and every name here is the one `MainNavigation` computed.
 */
internal data class WorkspaceShell(
  val backStack: MutableList<NavKey>,
  val appContainer: AppContainer,
  val spacePorts: EnteredSpacePorts,
  /** A Space whose harness installer the last screen asked the home to open, or null. */
  val spaceSettingsRequest: () -> String? = { null },
  val onSpaceSettingsRequestHandled: () -> Unit = {},
)

/**
 * The tab strip's state and its one entrance: opened documents, where each lives now, the strip's
 * opening order, the live titles a shell reports, the Running panel's rows, and the slot every
 * document entry draws itself in.
 */
internal data class DocumentStrip(
  val openDocuments: OpenDocuments,
  val openDocumentPaths: SnapshotStateMap<NavKey, String>,
  val openDocument: (String) -> Unit,
  val orderedTabs: List<NavKey>,
  val liveTabTitles: SnapshotStateMap<NavKey, String>,
  val runningTabs: List<RunningTab>,
  val tabbedPane: @Composable (@Composable (saveTabAs: (NavKey) -> Unit) -> Unit) -> Unit,
)

/** The holders two entries share: what a document publishes, and what outlives its tab. */
internal data class DocumentHandles(
  val outline: OpenDocumentOutline,
  val debugPanel: OpenDebugStack,
  val notebookCells: OpenNotebookCells,
  val retainedConsole: RetainedConsole,
  val notebookExecutions: NotebookExecutions,
  val contributionHost: SidePanelHost,
)

/**
 * The shell's chrome and the callbacks it reaches: which pane is showing, the width fact, the
 * browser's and the editor's pending requests, and the acts the bar and the pane can take.
 */
internal data class WorkspaceChrome(
  val twoPane: Boolean,
  /**
   * Which side panel is showing, **read where the pane composes**.
   *
   * A `ShownPanel?` value here was the panel chosen when `NavDisplay` built the Explorer entry:
   * the display keeps an entry's content, so a pick in the rail moved the selection and left the
   * pane drawing Files (`SidePaneNavigationTest.theRailSwapsTheFileBrowserForTheTableOfContents`).
   * The lambda closes over the state - every call reads it - which is what puts the read inside
   * the pane's own composition. `chrome.sidePanel()` at a call site that is not composed per pick
   * must not be hoisted into a `val`.
   */
  val sidePanel: () -> ShownPanel?,
  val onChoosePanel: (ShownPanel?) -> Unit,
  val closeTab: (NavKey) -> Unit,
  val leaveWorkspace: () -> Unit,
  /** Opens the entered Space's Settings at Harnesses, for an extension's no-harness pointer. */
  val harnessInstaller: SpaceHarnessInstallerOpener,
  /**
   * The row the browser marks - a lambda read where the pane composes, like [sidePanel]: a rename
   * moves the path in `openDocumentPaths` without touching the back stack, and an entry's content
   * is not rebuilt for that (`SidePaneNavigationTest.theRailSwapsTheFileBrowserForTheTableOfContents`).
   */
  val openDocumentPath: () -> String?,
  /**
   * Where the browser has been asked to go, **read where the pane composes**, like [sidePanel].
   *
   * A `String?` here was the request as of the moment `NavDisplay` built the entry that reads it,
   * which for a document is the moment it was opened - so a crumb tapped afterwards arrived as
   * null and the browser never moved. The lambda closes over the state, so the read happens inside
   * the pane's own composition and the request reaches it as it arrives
   * (`SidePaneNavigationTest.aBreadcrumbTappedInAnOpenNotebookMovesTheBrowser`).
   */
  val browseRequest: () -> String?,
  val onBrowseRequestHandled: () -> Unit,
  val revealRequest: MatchedLine?,
  val onRevealMatch: (MatchedLine) -> Unit,
  val onRevealHandled: () -> Unit,
  val browsedDirectory: String,
  val onBrowsedDirectory: (String) -> Unit,
  val openLauncher: () -> Unit,
  val newTerminal: (String) -> Unit,
  val openSettings: () -> Unit,
  val goToFolder: (String) -> Unit,
  val openLaunched: (LaunchedDocument) -> Unit,
)
