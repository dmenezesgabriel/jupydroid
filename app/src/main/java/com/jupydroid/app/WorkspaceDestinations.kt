package com.jupydroid.app

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.layout.PaneScaffoldDirective
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation3.ListDetailSceneStrategy
import androidx.compose.material3.adaptive.navigation3.rememberListDetailSceneStrategy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.jupydroid.app.ui.console.ConsoleScreen
import com.jupydroid.app.ui.console.ConsoleScreenSetup
import com.jupydroid.app.ui.console.ConsoleViewModel
import com.jupydroid.app.ui.editor.EditorScreen
import com.jupydroid.app.ui.editor.EditorScreenAsks
import com.jupydroid.app.ui.editor.EditorScreenSetup
import com.jupydroid.app.ui.editor.WorkspaceLinkAsks
import com.jupydroid.app.ui.fileeditor.FileEditorScreen
import com.jupydroid.app.ui.fileeditor.FileEditorScreenAsks
import com.jupydroid.app.ui.fileeditor.FileEditorScreenSetup
import com.jupydroid.app.ui.launcher.LauncherScreen
import com.jupydroid.app.ui.launcher.LauncherViewModel
import com.jupydroid.app.ui.settings.DiagnosticsViewModel
import com.jupydroid.app.ui.settings.LicencesScreen
import com.jupydroid.app.ui.settings.LicencesViewModel
import com.jupydroid.app.ui.settings.SettingsScreen
import com.jupydroid.app.ui.settings.SettingsScreenSetup
import com.jupydroid.app.ui.shell.WindowKeyRowHosted
import com.jupydroid.app.ui.shell.anyOpenDocumentDirty
import com.jupydroid.app.ui.shell.saveAllOpenDocuments
import com.jupydroid.app.ui.spaces.SpacesHomeScreen
import com.jupydroid.app.ui.spaces.SpacesHomeScreenSetup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Every entry the strip draws, as the builder `NavDisplay` asks for - named rather than inline so
 * a document's own content sits under two lambdas (the builder's and its entry's), not four.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
internal fun EntryProviderScope<NavKey>.workspaceEntries(
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  val container = shell.appContainer
  val ports = shell.spacePorts
  // No pane metadata, so the scene strategy declines it and the home takes the whole window.
  entry<SpacesHome> { SpacesHomeDestination(shell) }
  entry<Explorer>(metadata = ListDetailSceneStrategy.listPane()) {
    ExplorerDestination(shell, strip, handles, chrome)
  }
  contributedDocumentEntry(container.documentContributions, handles.contributionHost, strip.tabbedPane)
  documentEntries(shell, strip, handles, chrome)
  // The terminal's shell ends on the app scope, not a screen's - see `TerminalPaneViewModel.onCleared`.
  val terminalScope = container.applicationScope
  terminalEntry(ports.terminalGateway, terminalScope, container.terminalSettings, strip.liveTabTitles, strip.tabbedPane)
  entry<Launcher>(metadata = ListDetailSceneStrategy.detailPane()) {
    LauncherDestination(shell, strip, handles, chrome)
  }
  entry<Console>(metadata = ListDetailSceneStrategy.detailPane()) { console ->
    ConsoleDestination(console, shell, strip, handles, chrome)
  }
}

/** The documents an extension or the app opens by path: settings, licences, the two editors. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
private fun EntryProviderScope<NavKey>.documentEntries(
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  entry<Settings>(metadata = ListDetailSceneStrategy.detailPane()) {
    SettingsDestination(shell, strip)
  }
  entry<Licences>(metadata = ListDetailSceneStrategy.detailPane()) {
    LicencesDestination(shell, strip)
  }
  entry<FileEditor>(metadata = ListDetailSceneStrategy.detailPane()) { file ->
    FileEditorDestination(file, shell, strip, chrome)
  }
  entry<Editor>(metadata = ListDetailSceneStrategy.detailPane()) { editor ->
    EditorDestination(editor, shell, strip, handles, chrome)
  }
}

@Composable
private fun SpacesHomeDestination(shell: WorkspaceShell) {
  val container = shell.appContainer
  val backStack = shell.backStack
  SpacesHomeScreen(
    setup = SpacesHomeScreenSetup(
      spaceRepository = container.spaceRepository,
      spaceServers = container.spaceServers,
      spaceEnvironments = container.spaceEnvironments,
      stoppedKernelSpecs = container.stoppedSpaceKernelSpecs,
      spaceSizes = container.spaceSizes,
      spaceShell = container.spaceShell,
      installScripts = container.installScripts,
      languageServer = container.languageServer,
      requestedSpaceSettings = shell.spaceSettingsRequest(),
    ),
    onOpen = backStack::enterWorkspace,
    onSpaceSettingsRequestHandled = shell.onSpaceSettingsRequestHandled,
  )
}

@Composable
private fun ExplorerDestination(
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  val container = shell.appContainer
  val ports = shell.spacePorts
  val backStack = shell.backStack
  val openDocuments = strip.openDocuments
  val openDocument = strip.openDocument
  val orderedTabs = strip.orderedTabs
  val twoPane = chrome.twoPane
  val sidePanel = chrome.sidePanel()
  val onePanePanel = sidePanel.showingAtOnePane()
  val showingPanel = onePanePanel.takeIf { !twoPane } ?: sidePanel
  val applicationScope = container.applicationScope
  val leave = chrome.leaveWorkspace
  val closeTab = chrome.closeTab
  val newTerminal = chrome.newTerminal
  val browsedDirectory = chrome.browsedDirectory
  ShellSidePane(
    setup = ShellSidePaneSetup(
      showingPanel = showingPanel,
      onePanePanel = onePanePanel,
      // The one width fact, passed once. It used to arrive twice - as `showingPanel` and as a
      // `barSelection` that was `if (twoPane) null else onePanePanel` - and the side bar's
      // own border needed a third reading of it. Two parameters that have to agree
      // is a defect waiting to be written; the pane decides from the fact itself.
      twoPane = twoPane,
      appContainer = container,
      spacePorts = ports,
      outline = handles.outline,
      debugStack = handles.debugPanel,
      notebookCells = handles.notebookCells,
      openDocuments = openDocuments,
      openDocumentPath = chrome.openDocumentPath(),
      openTabs = strip.runningTabs,
      saveAllEnabled = anyOpenDocumentDirty(openDocuments),
      browseRequest = chrome.browseRequest(),
      browsedDirectory = browsedDirectory,
    ),
    asks = ShellSidePaneAsks(
      onChoosePanel = { panel -> chrome.onChoosePanel(panel) },
      openDocument = openDocument,
      onActivateTab = backStack::activateMainAreaTab,
      // The same gate the strip's ✕ runs through - a panel row's close is the identical act.
      onCloseTab = closeTab,
      // On the application's scope, so closing the panel mid-sweep cannot cut a write short;
      // on Main, because a refused save's reveal moves the back stack.
      onSaveAllTabs = {
        applicationScope.launch(Dispatchers.Main) {
          saveAllOpenDocuments(orderedTabs, openDocuments, backStack::activateMainAreaTab)
        }
      },
      onOpenSession = { session -> backStack.openRunningSession(session, orderedTabs, openDocument) },
      // `terminal:open` - the stack's open-or-reveal reattaches to the named shell's socket.
      onOpenTerminal = { session -> backStack.openTerminal(session.name) },
      onBrowseRequestHandled = chrome.onBrowseRequestHandled,
      onRevealMatch = chrome.onRevealMatch,
      // The bar's terminal item roots at the directory the explorer is showing - the same
      // cwd the launcher's Terminal card gets, hoisted so both reads answer the same path.
      onNewTerminal = { newTerminal(browsedDirectory) },
      onOpenSettings = chrome.openSettings,
      onLeaveWorkspace = leave,
      onOpenLauncher = chrome.openLauncher,
      onBrowsedDirectory = chrome.onBrowsedDirectory,
      harnessInstaller = chrome.harnessInstaller,
    ),
  )
}

@Composable
private fun SettingsDestination(shell: WorkspaceShell, strip: DocumentStrip) {
  val container = shell.appContainer
  val backStack = shell.backStack
  strip.tabbedPane {
    // No onBack, no width fact: leaving a document is the strip's own act now - the ✕ at
    // two panes, the destination-named arrow below - so a screen states only its content.
    SettingsScreen(
      setup = SettingsScreenSetup(
        editorSettingsRepository = container.editorSettings,
        themeSettingsRepository = container.themeSettings,
        appIconRepository = container.appIcon,
        applicationScope = container.applicationScope,
      ),
      onOpenLicences = { backStack.openLicences() },
      diagnostics = viewModel { DiagnosticsViewModel(container.errorLog, container.errorLogSharer) },
    )
  }
}

@Composable
private fun LicencesDestination(shell: WorkspaceShell, strip: DocumentStrip) {
  val container = shell.appContainer
  val documents = container.licenceDocuments
  strip.tabbedPane { LicencesScreen(viewModel { LicencesViewModel(documents) }) }
}

@Composable
private fun FileEditorDestination(
  file: FileEditor,
  shell: WorkspaceShell,
  strip: DocumentStrip,
  chrome: WorkspaceChrome,
) {
  val container = shell.appContainer
  val ports = shell.spacePorts
  val backStack = shell.backStack
  val openDocuments = strip.openDocuments
  val goToFolder = chrome.goToFolder
  strip.tabbedPane {
    FileEditorScreen(
      setup = FileEditorScreenSetup(
        path = file.path,
        workspaceRepository = ports.workspaceRepository,
        workspaceWatcher = ports.workspaceWatcher,
        workspaceFiles = ports.workspaceFiles,
        applicationScope = container.applicationScope,
        editorSettingsRepository = container.editorSettings,
        openDocuments = openDocuments,
        opening = file.opening,
        reveal = chrome.revealRequest,
      ),
      asks = FileEditorScreenAsks(
        // Its own entry, never the last: a file deleted from its tab is closed by the strip
        // first, and the screen's own close on hearing it go must then find nothing to remove
        // rather than the tab beneath (`DeletedTabTest`).
        onBack = { backStack.remove(file) },
        onGoToFolder = goToFolder,
        onFileMoved = { moved -> strip.openDocumentPaths[file] = moved },
        onRevealHandled = chrome.onRevealHandled,
      ),
    )
  }
}

@Composable
private fun EditorDestination(
  editor: Editor,
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  val container = shell.appContainer
  val ports = shell.spacePorts
  val backStack = shell.backStack
  val twoPane = chrome.twoPane
  val choose = chrome.onChoosePanel
  val retainedConsole = handles.retainedConsole
  strip.tabbedPane { saveTabAs ->
    EditorScreen(
      setup = EditorScreenSetup(
        notebookId = editor.notebookId,
        notebookRepository = ports.notebookRepository,
        workspaceRepository = ports.workspaceRepository,
        workspaceWatcher = ports.workspaceWatcher,
        workspaceFiles = ports.workspaceFiles,
        kernelGateway = ports.kernelGateway,
        kernelDebugger = ports.kernelDebugger,
        kernelSessions = ports.kernelSessions,
        kernelSpecs = ports.kernelSpecs,
        space = ports.space,
        languageServer = container.languageServer,
        languageServerClients = container.languageServerClients,
        notebookExporter = ports.notebookExporter,
        documentSharer = ports.documentSharer,
        applicationScope = container.applicationScope,
        activeCellRuns = container.activeCellRuns,
        notebookBreakpoints = container.notebookBreakpoints,
        editorSettingsRepository = container.editorSettings,
        wheelIndex = container.wheelIndex,
        outline = handles.outline,
        debugPanel = handles.debugPanel,
        notebookCells = handles.notebookCells,
        openDocuments = strip.openDocuments,
        opening = editor.opening,
        notebookExecutions = handles.notebookExecutions,
        // The one width fact this screen still reads: whether the debugger's bottom bar carries a
        // variables toggle (a side panel already shows it at two panes).
        twoPane = twoPane,
        reveal = chrome.revealRequest,
      ),
      asks = EditorScreenAsks(
        // `toc:show-panel` where there is a side area to activate, and null where there is not -
        // which is what puts the overlay up on a compact window instead.
        onShowTableOfContents = { choose(ShownPanel.Shell(SidePanel.TABLE_OF_CONTENTS)) }.takeIf { twoPane },
        onShowDebugger = { choose(ShownPanel.Shell(SidePanel.DEBUGGER)) }.takeIf { twoPane },
        onGoToFolder = chrome.goToFolder,
        openDocument = strip.openDocument,
        // Its own entry, as the file editor's is: the strip may have closed it already.
        onBack = { backStack.remove(editor) },
        onOpenConsole = { session ->
          retainedConsole.session = session
          backStack.openConsole(editor.notebookId)
        },
        // `docmanager:save-as` (`Ctrl Shift S`) - the strip's dialog, reached with this entry's
        // own key the way its menu reaches it.
        onSaveAs = { saveTabAs(editor) },
        onNotebookMoved = { moved -> strip.openDocumentPaths[editor] = moved },
        onRevealHandled = chrome.onRevealHandled,
      ),
    )
  }
}

@Composable
private fun LauncherDestination(
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  val ports = shell.spacePorts
  val console = handles.retainedConsole
  val cwd = chrome.browsedDirectory
  strip.tabbedPane {
    LauncherScreen(
      cwd = cwd,
      viewModel = viewModel {
        LauncherViewModel(
          ports = ports,
          consoleOrdinal = console::nextOrdinal,
        )
      },
      onLaunched = chrome.openLaunched,
    )
  }
}

@Composable
private fun ConsoleDestination(
  console: Console,
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
) {
  val container = shell.appContainer
  val ports = shell.spacePorts
  val openDocument = strip.openDocument
  val retainedConsole = handles.retainedConsole
  strip.tabbedPane {
    // Null only after a process death: the stack is restored from its Bundle, but a live
    // kernel session cannot round-trip through one, so there is nothing to compose against.
    val session = retainedConsole.session ?: return@tabbedPane
    ConsoleScreen(
      viewModel = viewModel { ConsoleViewModel(ports.kernelGateway, session, ports.kernelSessions) },
      setup = ConsoleScreenSetup(container.editorSettings, console.sessionPath, ports.workspaceRepository),
      asks = WorkspaceLinkAsks(openDocument, chrome.goToFolder),
    )
  }
}

/** The three facts the navigation surface draws with, hoisted out of `MainNavigation`'s body. */
internal data class NavSurface(
  val backStack: MutableList<NavKey>,
  val onBack: () -> Unit,
  val directive: PaneScaffoldDirective,
)

/**
 * The navigation surface, inside the row that holds the rail: `WindowKeyRowHosted`'s inset covers
 * this and nothing else. Its own composable so the entries' builder sits two lambdas deep
 * (this host's and `entryProvider`'s) rather than under `MainNavigation`'s row as well.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun RowScope.WorkspaceNavDisplay(
  shell: WorkspaceShell,
  strip: DocumentStrip,
  handles: DocumentHandles,
  chrome: WorkspaceChrome,
  surface: NavSurface,
) {
  WindowKeyRowHosted(modifier = Modifier.weight(1f)) {
    NavDisplay(
      backStack = surface.backStack,
      // **Back reaches the workspace's root before it leaves the workspace.** Android's own
      // principle: the start destination *"is also the last screen the user sees when they return
      // to the launcher after pressing the Back button"*
      // (`developer.android.com/guide/navigation/principles`). The browser is the workspace's root,
      // so backing out of a one-pane Search selects Files rather than leaving for the Spaces home -
      // and only on the browser, since over a document Back belongs to the document. Both rules
      // live here rather than in a `BackHandler`, which loses the gesture to the display's own.
      onBack = surface.onBack,
      // NavDisplay's default is the saveable-state decorator ALONE, so without this the
      // ViewModelStoreOwner inside an entry is the Activity: viewModel {} keys on the class name
      // and hands the second notebook the first one's ViewModel, id and all.
      //
      // Order is load-bearing. decorateEntry folds right, so the first in the list is the
      // outermost, and the ViewModel decorator has to sit inside the saveable one - it reads the
      // SavedStateRegistryOwner from its surroundings.
      entryDecorators = listOf(
        rememberSaveableStateHolderNavEntryDecorator(),
        rememberViewModelStoreNavEntryDecorator(),
      ),
      // Both entries stay entries; this only decides whether they are drawn one at a time or beside
      // each other. `ListDetailSceneStrategy` collects the matching entries into one scene and draws
      // each one's own `Content()`, so every decorator stays where it was - the property the
      // hand-written strategy this replaced existed for, and the reason
      // `NavigableListDetailPaneScaffold` is still not what this uses: it puts both panes in *one*
      // `NavEntry`.
      //
      // With one partition it declines the scene (`shouldHandleSinglePaneLayout` is false by
      // default), and NavDisplay falls through to its single-pane default.
      //
      // **`PopLatest`, not the library's default, and it is not a preference.** With both panes
      // expanded, `PopUntilScaffoldValueChange` looks for an earlier destination whose scaffold
      // value differs and never finds one - the list alone still lays out as two panes - so
      // `getPreviousDestinationIndex` returns -1, `previousEntries` comes back empty, and the scene
      // pops *every* entry. Measured on the tablet: back from a notebook left the app for the home
      // screen. `PopLatest` pops exactly one, which is what
      // `TwoPaneScene.previousEntries = entries.dropLast(1)` did.
      sceneStrategy = rememberListDetailSceneStrategy(
        backNavigationBehavior = BackNavigationBehavior.PopLatest,
        directive = surface.directive,
      ),
      entryProvider = entryProvider { workspaceEntries(shell, strip, handles, chrome) },
    )
  }
}
