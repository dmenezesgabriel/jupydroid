package com.jupydroid.app

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberNavBackStack
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.import.SharedNotebook
import com.jupydroid.app.ui.shell.TabbedDocumentPane
import com.jupydroid.app.ui.shell.rememberMainAreaCloseGate
import com.jupydroid.app.ui.spaces.StopSpaceForSettingsDialog
import com.jupydroid.extension.api.SpaceHarnessInstallerOpener

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun MainNavigation(
  appContainer: AppContainer,
  sharedNotebook: SharedNotebook?,
  onImportConsumed: () -> Unit,
  importReports: SnackbarHostState = remember { SnackbarHostState() },
  // Passed in rather than read at the point of use, for the reason `CellActionsTest` records:
  // a test states the branch it means, and a `ForcedSize` cannot isolate it anyway - the override
  // sizes layout and measure together (adaptive 1.3.0 reads the container through
  // `LocalDensity.current`, https://issuetracker.google.com/issues/358626778), so "wide window,
  // told one pane" is `forcedToOnePane`'s to draw.
  twoPane: Boolean = isWindowWideEnoughForTwoPanes(),
  /**
   * Where the open document publishes its structure for the shell's side panel to draw.
   *
   * Remembered here rather than owned by [AppContainer], and the lifetime is the argument: a
   * process-scoped holder would survive a rotation still carrying a jump closed over a disposed
   * composition's `LazyListState`. Passed in so a test can read what a real editor entry published.
   */
  outline: OpenDocumentOutline = remember { OpenDocumentOutline() },
  /** [OpenDocumentOutline]'s own seam, crossed for the debugger's side panel - see [OpenDebugStack]. */
  debugPanel: OpenDebugStack = remember { OpenDebugStack() },
  /** [OpenDocumentOutline]'s own seam, crossed for a contributed panel - see [OpenNotebookCells]. */
  notebookCells: OpenNotebookCells = remember { OpenNotebookCells() },
  /**
   * Where every open document is reached by path, for something that is not its own screen -
   * today, the search panel's replace.
   *
   * Retained by the activity, as the documents it holds are - see [RetainedOpenDocuments].
   */
  openDocuments: OpenDocuments = rememberRetainedOpenDocuments(),
) {
  // The Spaces home is what the app opens on: a Space is chosen and managed before it is entered,
  // never from a panel inside one - see [SpacesHome]. Entering one pushes the explorer, the
  // workspace's own root, which has no separate recents screen beside it, as JupyterLab has none.
  val backStack = rememberNavBackStack(SpacesHome)
  // The entered Space's ports, off the browser's key: every workspace entry binds to that one Space.
  val enteredSpaceId = backStack.enteredSpaceId()
  val spacePorts = appContainer.portsOf(enteredSpaceId)
  // `EnteredSpacePorts.space` carries only the id as its name for non-base Spaces; the stop
  // confirmation names the Space the user made, read from its record.
  var enteredSpaceName by remember(enteredSpaceId) { mutableStateOf<String?>(null) }
  LaunchedEffect(enteredSpaceId) {
    val spaceRepository = appContainer.spaceRepository
    val spaces = spaceRepository.spaces()
    val enteredSpace = spaces.firstOrNull { it.id == enteredSpaceId }
    enteredSpaceName = enteredSpace?.name
  }
  // Which side panel is showing, or null when the area is collapsed - see [SidePanel.chosen].
  // Saved rather than remembered, because a rotation is what most often brings the rail into range
  // in the first place, and `SidePanel?` round-trips through a Bundle unaided.
  var sidePanel by rememberSaveable { mutableStateOf<ShownPanel?>(ShownPanel.Shell(SidePanel.FILES)) }
  // The strip's opening order, live paths and live titles - see [RetainedTabStrip] for each.
  val tabStrip = rememberRetainedTabStrip()
  val openDocumentPaths = tabStrip.liveDocumentPaths
  val openTabOrder = tabStrip.openingOrder
  val orderedTabs = backStack.mainAreaTabs().orderedAsOpened(openTabOrder)
  val liveTabTitles = tabStrip.liveTabTitles
  LaunchedEffect(orderedTabs) { reconcileOpenTabs(orderedTabs, openTabOrder, liveTabTitles, openDocumentPaths) }
  /**
   * `application:close`'s dirty gate, mounted here rather than inside an entry - the Running
   * panel's row close reaches it too, and the dialog must outlive whichever tab opened the ask.
   * [orderedTabs] is the strip's opening order, so a current tab's close re-selects the sibling
   * the eye expects.
   */
  val closeGate = rememberMainAreaCloseGate(backStack, orderedTabs, openDocuments, openDocumentPaths)
  // The Running panel's Open Tabs section - `labShell.widgets('main')` in the strip's own order,
  // titled by the same `title.label` the strip draws.
  val runningTabs = orderedTabs.map { tab ->
    RunningTab(tab, tab.runningTabTitle(openDocuments, openDocumentPaths, liveTabTitles))
  }
  // One strip for the six detail entries, so an entry states its screen and nothing else - the
  // strip's model is the stack and these four holders, identical for all six.
  val openDocument = rememberDocumentOpener(backStack, appContainer, openDocuments)
  // `content` is handed the tab's `docmanager:save-as` - see `TabbedDocumentPane`'s parameter -
  // because the notebook's own `Ctrl Shift S` reaches the shell's dialog through it.
  val tabbedPane: @Composable (@Composable (saveTabAs: (NavKey) -> Unit) -> Unit) -> Unit = { content ->
    TabbedDocumentPane(
      backStack,
      openDocuments,
      openDocumentPaths,
      orderedTabs,
      liveTabTitles,
      spacePorts.workspaceRepository,
      spacePorts.workspaceFiles,
      // The one width fact the strip reads: below two panes it leads with the Up affordance,
      // because the document is the whole window there and leaving it goes back.
      twoPane = twoPane,
      onCloseTab = closeGate.closeTab,
      onLeaveWorkspace = closeGate.leaveWorkspace,
      onOpenDocument = openDocument,
      documentCheckpoints = spacePorts.documentCheckpoints,
      documentContributions = appContainer.documentContributions,
      onShowSidePanel = { sidePanel = it },
      content = content,
    )
  }
  // The open Console's session and the count that titles the next one - see [RetainedConsole].
  val retainedConsole = rememberRetainedConsole()
  // The runs that outlived their screens' entries - see [RetainedNotebookExecutions].
  val notebookExecutions = rememberRetainedNotebookExecutions()
  // The directory the explorer is showing, reported up rather than pulled - the launcher's `cwd`,
  // which the reference keeps bound to the filebrowser's path (`ILauncher.cwd` follows the browser
  // widget's). Saveable so a rotation does not send the launcher back to the root the explorer
  // left.
  var browsedDirectory by rememberSaveable { mutableStateOf("") }
  // A Chat panel with no harness asks the Spaces home for this Space's Settings at Harnesses; the
  // request travels beside the back stack, as `browseRequest` and `revealRequest` do, and is
  // consumed once the home has opened the dialog.
  var spaceSettingsRequest by remember { mutableStateOf<String?>(null) }
  // A running Space is asked about before leaving, so Cancel stays in Chat with the Space running.
  var stopSpaceForSettings by remember { mutableStateOf<Space?>(null) }
  val leaveForSpaceSettings: (String) -> Unit = { spaceId ->
    closeGate.leaveWorkspaceThen { spaceSettingsRequest = spaceId }
  }
  val harnessInstaller = SpaceHarnessInstallerOpener {
    val space = spacePorts.space
    val spaceId = space.id
    val servers = appContainer.spaceServers
    val runningIds = servers.running
    val isRunning = spaceId in runningIds.value
    when (isRunning) {
      true -> stopSpaceForSettings = space
      false -> leaveForSpaceSettings(spaceId)
    }
  }
  val contributionHost = rememberContributionHost(
    appContainer,
    spacePorts,
    ContributionHostSources(browsedDirectory, notebookCells, openDocument, harnessInstaller),
  )

  /**
   * Whether the launcher on top of the stack got there by `maybeCreate` rather than by a tap.
   *
   * The fill is a *placeholder for an empty detail area* - and at one pane there is no detail area,
   * so a window that narrows onto it pops it back to the panel the user was actually looking at
   * (which is `aWindowThatNarrowsOntoSearchKeepsIt`'s contract: a rotation mid-search keeps the
   * search). A launcher the user opened from the bar or rail is a real destination and survives,
   * exactly as an open document does - the flag is the whole difference between the two.
   */
  val launcherIsFill = remember { mutableStateOf(false) }

  val newTerminal = rememberNewTerminal(backStack, spacePorts.terminalGateway)

  val openLauncher: () -> Unit = {
    launcherIsFill.value = false
    backStack.openLauncher()
  }
  // Where the browser has been asked to go from *outside* its own entry - the open document's
  // breadcrumb. Plain hoisted state rather than an `OpenDocumentOutline`-style holder,
  // because that one exists for something flowing **sideways** between two entries and this flows
  // down from their common parent: the editor asks here, and here is already above the browser.
  var browseRequest by remember { mutableStateOf<String?>(null) }
  // The match a search result was opened from, on its way to the editor that has to land on it.
  // **Beside the route rather than inside it**, which `browseRequest` is the precedent for and the
  // `FileEditor` key is the reason: `NavEntry.contentKey` defaults to the key's `toString()`, so a
  // match carried in the key would make the same file opened from search and from the browser two
  // entries with two `ViewModelStore`s - two editors on one document.
  var revealRequest by remember { mutableStateOf<MatchedLine?>(null) }
  // Which row the pane beside the browser belongs to, and **only while there is a pane beside it**.
  // In one window the browser is on screen exactly when nothing is open, so a marked row would
  // point at a pane that is not there. The document's path comes from `openDocumentPaths` rather
  // than from the key, because a rename moves the file and the key keeps the path it was opened
  // under - and now that several editors can sit in the stack, each reports its own.
  //
  // A lambda, not its value, for `sidePanel`'s reason: the browser reads it where its pane
  // composes. A rename moves the path in `openDocumentPaths` without touching the back stack, and
  // an entry's content is built when the display builds the entry - a value read here is the path
  // the document was opened under, and the row stays unmarked until a navigation
  // (`SidePaneNavigationTest.theRailSwapsTheFileBrowserForTheTableOfContents`).
  val openDocumentPath: () -> String? = {
    backStack.lastOrNull()?.liveDocumentPath(openDocumentPaths).takeIf { twoPane }
  }
  // The scene strategy measures the window for itself, so a caller that was *told* how many panes
  // to draw has to be able to overrule it - otherwise `twoPane` would decide the row marking above
  // and not the layout, and the two would disagree. Same boolean, both halves.
  val measured = paneScaffoldDirective()
  // **A one-pane window has no side area, so its panel *is* the window** - and that once meant
  // the browser and nothing else, because the rail is drawn only `if (twoPane)` below while
  // `sidePanel` is `rememberSaveable`. A tablet rotated to portrait (1280dp landscape is two panes,
  // 800dp portrait is one) kept drawing the panel it had with no rail to switch away from it and no
  // way back to the files but killing the app. The bottom bar leaves Files and Search, so
  // only the table of contents still falls back - it has no item there, and its own route at this
  // width is the overlay the notebook's menu opens.
  //
  // An override rather than a reset, so rotating back restores the panel the user had chosen.
  //
  // The two are held apart because the bar needs the **non-null** answer to mark its selection,
  // where `showingPanel` still has a collapsed state to carry for the two-pane case.
  val onePanePanel = sidePanel.showingAtOnePane()
  val showingPanel = onePanePanel.takeIf { !twoPane } ?: sidePanel
  // **A collapsed side area is a one-pane layout**, which is what `collapseLeft` does there:
  // the panel goes and the document area takes the width, while the activity bar stays
  // (`packages/application/src/shell.ts:2383-2394`). So the collapse is spelled here rather
  // than inside the pane, and the notebook actually gains the 360dp.
  val directive = measured.takeIf { twoPane && showingPanel != null } ?: measured.forcedToOnePane()
  val backSelectsFiles =
    !twoPane && onePanePanel != ShownPanel.Shell(SidePanel.FILES) && backStack.lastOrNull() is Explorer

  // The VIEW intent - opened in the Space entered, or in base from the home; see the effect's own KDoc.
  ImportedNotebookEffect(sharedNotebook, appContainer, backStack, openDocument, onImportConsumed, importReports)

  // `maybeCreate` and the fill's provenance - extracted with the rest of the launcher lifecycle,
  // for the same reason `openLaunched` below is: a lambda's branches count toward this function's
  // complexity budget.
  LauncherFillEffect(backStack, appContainer.launcherSettings, twoPane, launcherIsFill)

  val goToFolder: (String) -> Unit = browseToFolder(
    twoPane,
    { browseRequest = it },
    { sidePanel = ShownPanel.Shell(SidePanel.FILES) },
    backStack::bringBrowserForward,
  )

  // A hoisted lambda like `goToFolder`, for the same reason: the card-to-document mapping is the
  // navigation's own, not the launcher's - and the `when` inside it must not count toward this
  // function's complexity budget.
  val openLaunched = rememberLaunchHandler(backStack, openDocument) { retainedConsole.session = it }
  // The composition root's facts, grouped for the destinations in `WorkspaceDestinations.kt`:
  // each destination names the same few things, and the groups keep every signature under
  // detekt's parameter cap without hiding which facts it reads.
  val shell = WorkspaceShell(
    backStack,
    appContainer,
    spacePorts,
    spaceSettingsRequest = { spaceSettingsRequest },
    onSpaceSettingsRequestHandled = { spaceSettingsRequest = null },
  )
  val strip = DocumentStrip(
    openDocuments = openDocuments,
    openDocumentPaths = openDocumentPaths,
    openDocument = openDocument,
    orderedTabs = orderedTabs,
    liveTabTitles = liveTabTitles,
    runningTabs = runningTabs,
    tabbedPane = tabbedPane,
  )
  val handles = DocumentHandles(
    outline = outline,
    debugPanel = debugPanel,
    notebookCells = notebookCells,
    retainedConsole = retainedConsole,
    notebookExecutions = notebookExecutions,
    contributionHost = contributionHost,
  )
  val chrome = WorkspaceChrome(
    twoPane = twoPane,
    sidePanel = { sidePanel },
    onChoosePanel = { chosen -> sidePanel = chosen },
    closeTab = closeGate.closeTab,
    leaveWorkspace = closeGate.leaveWorkspace,
    harnessInstaller = harnessInstaller,
    openDocumentPath = openDocumentPath,
    browseRequest = browseRequest,
    onBrowseRequestHandled = { browseRequest = null },
    revealRequest = revealRequest,
    onRevealMatch = { match -> revealRequest = match },
    onRevealHandled = { revealRequest = null },
    browsedDirectory = browsedDirectory,
    onBrowsedDirectory = { browsed -> browsedDirectory = browsed },
    openLauncher = openLauncher,
    newTerminal = newTerminal,
    openSettings = { backStack.openSettings() },
    goToFolder = goToFolder,
    openLaunched = openLaunched,
  )
  // Hoisted like the other lambdas: `NavDisplay`'s `onBack` runs under the shell's two content
  // lambdas, where its own nested lambda would count as a further level.
  val onBack: () -> Unit = {
    goBack(backSelectsFiles, twoPane, backStack) { sidePanel = ShownPanel.Shell(SidePanel.FILES) }
  }

  // **The activity bar is beside the whole shell, not inside the side area.** The reference's
  // `hboxPanel` holds `leftHandler.sideBar` next to the split that contains both the panel and the
  // document area (`packages/application/src/shell.ts:468-477`), which is what lets the area
  // collapse to the bar alone. An earlier plan row said "the left edge of the list pane"; reading the
  // shell corrected it.
  //
  // Only where there is room for two panes: a compact window gets the bar instead, and a rail
  // there would spend a quarter of a 320dp screen on chrome. And only inside a workspace: the bar
  // is the workspace's, and the Spaces home is entered before any of its panels mean anything.
  Row(modifier = Modifier.fillMaxSize()) {
    if (twoPane && backStack.isInWorkspace()) ActivityRail(shell, chrome)
    // The rail is *outside* the hosted region on purpose: `WindowKeyRowHosted`'s `imePadding`
    // shrinks everything it contains by the keyboard's height, and inside it the rail's foot
    // rows rode the inset up over the destinations (`RailAnchoredAboveKeyboardTest`).
    WorkspaceNavDisplay(shell, strip, handles, chrome, NavSurface(backStack, onBack, directive))
  }
  stopSpaceForSettings?.let { space ->
    StopSpaceForSettingsDialog(
      spaceName = enteredSpaceName ?: space.name,
      onStop = {
        stopSpaceForSettings = null
        leaveForSpaceSettings(space.id)
      },
      onDismiss = { stopSpaceForSettings = null },
    )
  }
}
