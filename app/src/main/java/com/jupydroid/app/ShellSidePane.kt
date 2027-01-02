package com.jupydroid.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.app.ui.environments.EnvironmentsSidePanel
import com.jupydroid.app.ui.environments.EnvironmentsSidePanelSetup
import com.jupydroid.app.ui.explorer.ExplorerScreen
import com.jupydroid.app.ui.explorer.ExplorerScreenAsks
import com.jupydroid.app.ui.explorer.ExplorerScreenSetup
import com.jupydroid.app.ui.shell.ContributedSidePanel
import com.jupydroid.app.ui.shell.DebuggerSidePanel
import com.jupydroid.app.ui.shell.RunningSidePanel
import com.jupydroid.app.ui.shell.RunningSidePanelAsks
import com.jupydroid.app.ui.shell.RunningSidePanelSetup
import com.jupydroid.app.ui.shell.SearchSidePanel
import com.jupydroid.app.ui.shell.SidePanelBar
import com.jupydroid.app.ui.shell.SidePanelBarAsks
import com.jupydroid.app.ui.shell.SidePanelBarReading
import com.jupydroid.app.ui.shell.TableOfContentsSidePanel
import com.jupydroid.app.ui.shell.WorkspaceReplace
import com.jupydroid.app.ui.shell.trailingBorder

/**
 * The shell's side pane: the one panel it is showing, and - where it is the whole window - the bar
 * that changes which.
 *
 * Beside two panes this is the list pane and the activity bar is the rail left of the whole shell
 * (`SidePanelRail`). In one window it *is* the window, and the activity bar is under it.
 *
 * ```
 * entry<Explorer>(metadata = ListDetailSceneStrategy.listPane()) { ShellSidePane(setup, asks) }
 * ```
 *
 * What it reads is [ShellSidePaneSetup] and what it asks is [ShellSidePaneAsks]; each parameter's
 * meaning is documented on its field there.
 */
@Composable
fun ShellSidePane(setup: ShellSidePaneSetup, asks: ShellSidePaneAsks) {
  val container = setup.appContainer
  // **`sideBar.border`, drawn by the side bar itself** - the seam between this pane and the
  // document, which the reference states (`workbench/common/theme.ts:623`, *"on the side separating
  // to the editor"*) and this app once drew nowhere: the panel's band ended at x661 and the page's
  // began at x662 with no column between them.
  // Only beside two panes, because at one pane
  // this pane *is* the window and its trailing edge is the screen's.
  val separated = when (setup.twoPane) {
    true -> Modifier.trailingBorder(chromePalette.sideBarBorder)
    false -> Modifier
  }
  Column(modifier = Modifier.fillMaxSize().then(separated)) {
    Box(modifier = Modifier.weight(1f).then(panelInsets(hasBar = !setup.twoPane))) {
      PanelContent(setup, asks)
    }
    // **The bar is drawn here and nowhere else**, which is what keeps it off an open document: in
    // one window `NavDisplay` composes only the top entry, so a bar spelled beside it would sit
    // under the notebook too. That is Android's own rule - a navigation bar carries top-level
    // destinations - and the difference was costed: an 80dp bar is 20% of the 400.0dp cell list at
    // 320dp, a width at which 48dp had already been fought for. Here it costs the document
    // nothing.
    //
    // Never `SidePanel.chosen`: re-picking here would collapse the only thing on screen.
    if (!setup.twoPane) {
      SidePanelBar(
        reading = SidePanelBarReading(
          selected = setup.onePanePanel,
          contributions = container.sidePanelContributions,
        ),
        asks = SidePanelBarAsks(
          onChoose = asks.onChoosePanel,
          onOpenLauncher = asks.onOpenLauncher,
          onNewTerminal = asks.onNewTerminal,
          onOpenSettings = asks.onOpenSettings,
          onLeaveWorkspace = asks.onLeaveWorkspace,
        ),
      )
    }
  }
}

/**
 * What the panel above the bottom bar must **not** reserve a second time.
 *
 * Every side panel is a `Scaffold` and none sets `contentWindowInsets`, so each reserves the system
 * navigation-bar inset at its foot - and `NavigationBar` reserves it again underneath. Left alone
 * that is a gap between the last row and the bar, which is the doubled-window-inset defect in a
 * new place. Consumed only where a bar is drawn: with none, the panel really is the window's foot.
 */
@Composable
private fun panelInsets(hasBar: Boolean): Modifier = when (hasBar) {
  true -> Modifier.consumeWindowInsets(WindowInsets.navigationBars)
  false -> Modifier
}

/**
 * The side area draws **one** panel, which is the reference's own arrangement:
 * `SideBarHandler._onCurrentChanged` hides the outgoing widget and shows the incoming one
 * (`packages/application/src/shell.ts:2630-2643`). The collapsed branch draws nothing here
 * and the caller's directive has already dropped this pane, so it is unreachable - a one-pane
 * window has no side area to collapse, and `SidePanel.showingAtOnePane` never answers null.
 *
 * Its own composable so the dispatch sits at the first level: under `ShellSidePane`'s column and
 * box lambdas the `when` was the third.
 */
@Composable
private fun PanelContent(setup: ShellSidePaneSetup, asks: ShellSidePaneAsks) {
  val container = setup.appContainer
  val ports = setup.spacePorts
  val outline = setup.outline
  val debugStack = setup.debugStack
  val contributions = container.sidePanelContributions
  val space = ports.space
  val contributed = (setup.showingPanel as? ShownPanel.Contributed)
    ?.let { shown -> contributions.find { it.id == shown.id } }
  if (contributed != null) {
    ContributedSidePanel(
      contributed,
      rememberContributionHost(
        container,
        ports,
        setup.browsedDirectory,
        setup.notebookCells,
        ContributionHostAsks(asks.openDocument, asks.harnessInstaller),
      ),
    )
    return
  }
  when ((setup.showingPanel as? ShownPanel.Shell)?.panel) {
    SidePanel.TABLE_OF_CONTENTS -> TableOfContentsSidePanel(outline = outline.current)
    SidePanel.DEBUGGER -> DebuggerSidePanel(
      stack = debugStack.current,
      onExpand = debugStack::expand,
      onSelectFrame = debugStack::selectFrame,
      onEvaluate = debugStack::evaluate,
    )
    SidePanel.RUNNING ->
      RunningSidePanel(
        setup = RunningSidePanelSetup(
          kernelSessions = ports.kernelSessions,
          terminalGateway = ports.terminalGateway,
          openTabs = setup.openTabs,
          saveAllEnabled = setup.saveAllEnabled,
          documentContributions = container.documentContributions,
        ),
        asks = RunningSidePanelAsks(
          onActivateTab = asks.onActivateTab,
          onCloseTab = asks.onCloseTab,
          onSaveAllTabs = asks.onSaveAllTabs,
          onOpenSession = asks.onOpenSession,
          onOpenTerminal = asks.onOpenTerminal,
        ),
      )
    SidePanel.ENVIRONMENTS ->
      EnvironmentsSidePanel(
        setup = EnvironmentsSidePanelSetup(
          spaceEnvironments = container.spaceEnvironments,
          spaceEnvironmentCreation = container.spaceEnvironmentCreation,
          spaceKernelRegistration = container.spaceKernelRegistration,
          workspaceRepository = ports.workspaceRepository,
          spaceId = space.id,
        ),
      )
    SidePanel.SEARCH -> SearchPanel(setup, asks)
    null -> Unit
    SidePanel.FILES -> FilesPanel(setup, asks)
  }
}

@Composable
private fun SearchPanel(setup: ShellSidePaneSetup, asks: ShellSidePaneAsks) {
  val ports = setup.spacePorts
  val openDocuments = setup.openDocuments
  // Built here and not in `AppContainer`, because the registry it needs is the shell's
  // own state rather than a process-wide implementation: `openDocuments` is remembered by
  // this composition and a container outlives every one of them.
  val replace = remember(ports) {
    WorkspaceReplace(openDocuments, ports.notebookRepository, ports.workspaceRepository)
  }
  val reveal = asks.onRevealMatch
  val openDocument = asks.openDocument
  SearchSidePanel(
    searcher = ports.workspaceSearcher,
    replace = replace,
    // The path is what opens a document, exactly as the browser's own rows hand one up -
    // `docmanager:open` decides the editor from the path and nothing else. The match
    // travels beside it, because `openEditor` takes a `selection` as well as a resource
    // (`searchView.ts:2245-2256`) and the panel is the only thing that knows which result
    // was tapped.
    onOpenMatch = { file, match ->
      reveal(match)
      openDocument(file.path)
    },
  )
}

@Composable
private fun FilesPanel(setup: ShellSidePaneSetup, asks: ShellSidePaneAsks) {
  val ports = setup.spacePorts
  val container = setup.appContainer
  val openDocument = asks.openDocument
  ExplorerScreen(
    setup = ExplorerScreenSetup(
      workspaceRepository = ports.workspaceRepository,
      workspaceFiles = ports.workspaceFiles,
      notebookRepository = ports.notebookRepository,
      kernelSpecs = ports.kernelSpecs,
      space = ports.space,
      recentDocuments = ports.recentDocuments,
      explorerSettings = container.explorerSettings,
    ),
    asks = ExplorerScreenAsks(
      // The entry's path *is* the notebook's id - `Contents.IModel.path`, suffix included -
      // so there is nothing to translate. It briefly was not, and the suffix went on twice:
      // `Nested.ipynb.ipynb` opened nothing.
      onOpenFile = { file -> openDocument(file.path) },
      onOpenRecent = openDocument,
      onBrowseRequestHandled = asks.onBrowseRequestHandled,
      onBrowsedDirectory = asks.onBrowsedDirectory,
      // No arrow at all: this is the first screen now, so there is nowhere to go back *to*.
      // Back still climbs the workspace while there is a parent - `filebrowser:go-up` - and
      // at the root it leaves the app, which is what nothing swallowing it means.
      onBack = null,
    ),
    openDocumentPath = setup.openDocumentPath,
    browseRequest = setup.browseRequest,
  )
}
