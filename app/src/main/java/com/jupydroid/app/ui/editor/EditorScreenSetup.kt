package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.OpenDebugStack
import com.jupydroid.app.OpenDocumentOutline
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.OpenNotebookCells
import com.jupydroid.app.data.fake.FakeKernelSessions
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeWheelIndex
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceWatcher
import com.jupydroid.app.di.AppPlatformPorts
import com.jupydroid.app.di.AppRuntimePorts
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.di.EnteredExecutionPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.model.NotebookBreakpoints
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.DocumentSharer
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.NotebookExporter
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.WheelIndex
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.domain.port.WorkspaceWatcher
import kotlinx.coroutines.CoroutineScope

/**
 * What one notebook entry is built from: the document it opens, the ports its [EditorViewModel] is
 * made of, and the four values the screen draws or publishes with - as one value.
 *
 * [EditorScreen] was told twenty-seven of these beside nine acts, a modifier and its view model.
 * This is not a reading of one subject the way a cell's is ([CellHeaderState]'s rule, ADR-0245): it
 * is a *dependency set*, and it travels as one value because the same list of thirty-eight
 * parameters is what a destination would otherwise enumerate and keep in step with the screen
 * (ADR-0241).
 *
 * **Twenty-one of its members are exactly [EditorViewModel]'s constructor**, which is what
 * [editorViewModel] builds from them - the mapping is hidden here rather than repeated at the call
 * site. The other six are what the screen itself draws and publishes: the Space's repository the
 * notebook pane resolves images and links with, where an export goes, the three holders this entry
 * publishes to the shell's panels, the one width fact and the search result it was opened to land
 * on.
 *
 * **Values only, and two screens built from the same entry compare equal.** Every field a caller
 * supplies the same reference for compares structurally, and the destination supplies all
 * twenty-seven; a field left at its default is a fresh instance at each construction, which is the
 * rule ADR-0246 states for a holder built from references - a caller that needs the value to compare
 * equal passes every one. The three holders defaulted below exist for a test that drives this screen
 * alone, and the view model they are handed to is built once per entry.
 *
 * ```
 * EditorScreen(setup = EditorScreenSetup(notebookId = "nb-1", …), acts = EditorScreenAsks(…))
 * ```
 */
@Immutable
data class EditorScreenSetup(
  /** The notebook this entry opens - what the file's name is, until a rename moves it. */
  val notebookId: String,
  val notebookRepository: NotebookRepository,
  /** Read for the images and links a notebook's Markdown names, and written for an export. */
  val workspaceRepository: WorkspaceRepository,
  /** Hears the file written by anything else. Defaulted for a test that drives this screen alone. */
  val workspaceWatcher: WorkspaceWatcher = FakeWorkspaceWatcher(),
  /** Only listened to: a rename made beside this document moves it. Defaulted as [workspaceWatcher] is. */
  val workspaceFiles: WorkspaceFiles = FakeWorkspaceFiles(),
  val kernelGateway: KernelGateway,
  /** DAP over the same kernel session - the handshake `EditorViewModel.debugger` sends. */
  val kernelDebugger: KernelDebugger,
  /**
   * The Space's language server - the completion source, asked before the kernel. Defaulted the
   * way [openDocuments] is, for the tests that drive this screen alone.
   */
  val languageServer: LanguageServerPort = FakeLanguageServerPort(),
  val languageServerClients: LanguageServerClients = LanguageServerClients(),
  /**
   * The Running panel's "a session ended" feed, so its shutdown lands this notebook on No
   * Kernel - `session.disposed`'s route in the reference. Defaulted as [languageServer] is.
   */
  val kernelSessions: KernelSessions = FakeKernelSessions(),
  /**
   * The kernelspec catalogue the picker lists and the saved `kernelspec.name` resolves through -
   * `specsManager.specs` in the reference. Defaulted as [kernelSessions] is.
   */
  val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
  /** The entered Space, whose server runs this notebook's kernel. Defaulted as [kernelSpecs] is. */
  val space: Space = BASE_SPACE,
  /** `notebook:export-to-format` - see [NotebookExport]. Not a kernel act. */
  val notebookExporter: NotebookExporter,
  /** Where an exported file goes next, from the report that says it was written. */
  val documentSharer: DocumentSharer,
  val applicationScope: CoroutineScope,
  /** The app's count of runs in flight, which the idle backstop reads; see [ActiveCellRuns]. */
  val activeCellRuns: ActiveCellRuns,
  /**
   * `notebook:toggle-autoclosing-brackets`, universal - read here rather than through the
   * ViewModel, because it is app state and not a fact about this document.
   */
  val editorSettingsRepository: EditorSettingsRepository,
  /**
   * Where this document publishes its structure for the shell's side panel - see
   * [OpenDocumentOutline]. Not a table of contents drawn here; the one place the headings are
   * derived, offered to the pane that cannot reach this entry's [EditorViewModel].
   */
  val outline: OpenDocumentOutline,
  /** Where this document publishes its stop's call stack and variables - see [OpenDebugStack]. */
  val debugPanel: OpenDebugStack,
  /** Where this document publishes its cells and its insert - see [OpenNotebookCells]. */
  val notebookCells: OpenNotebookCells,
  /**
   * Where this document says it is open, so a workspace replace edits its cells rather than
   * rewriting the file underneath it. Defaulted for a test that drives this screen alone.
   */
  val openDocuments: OpenDocuments = OpenDocuments(),
  /** Where a breakpoint outlives this screen's `EditorViewModel`; see [NotebookBreakpoints]. */
  val notebookBreakpoints: NotebookBreakpoints = NotebookBreakpoints(),
  /** Where a detached run is handed when this screen clears - see [NotebookExecutions]. */
  val notebookExecutions: NotebookExecutions = NotebookExecutions(),
  /** Which of [notebookId]'s opens this screen's tab is - see `DocumentOpening`. */
  val opening: Int = 0,
  /** What PyPI publishes, so a `%pip` miss is explained from its files; see [PipInstallExplanation]. */
  val wheelIndex: WheelIndex = FakeWheelIndex(),
  /**
   * Whether a browser is drawn beside this notebook, which decides one thing in the screen: whether
   * the debugger's bottom bar carries a variables toggle - see [EditorBottomBars]. How the document
   * is left is the tab strip's own act (the ✕ at two panes, the arrow below).
   *
   * **A second reading of the width, and it is worth naming as one.** [EditorScreenAsks.onShowTableOfContents]
   * is null for the same underlying reason - there is no side area to activate - and the two are
   * derived from one `twoPane` at the single call site, so they cannot disagree there. They are not
   * folded because they answer different questions of different widgets: one is *"is there a panel
   * to ask"*, whose lambda differs in body and not only in presence, and this is *"is the browser
   * already on screen"*. The rule against two parameters is about one widget's state.
   */
  val twoPane: Boolean = false,
  /**
   * A workspace search result this notebook was opened from, to be landed on - the notebook half of
   * what [com.jupydroid.app.ui.fileeditor.FileEditorScreen] already does for a plain file.
   *
   * Null for every other way of opening a notebook, which is every way but a search result. The same
   * request the file editor takes, because the panel does not know - and should not - which of the
   * two a path opens: `docmanager:open` decides the editor from the path alone, and the match travels
   * beside it either way.
   */
  val reveal: MatchedLine? = null,
) {
  /**
   * The screen's view model, built from the owner values it groups - the Space's ports and the
   * app-lifetime collaborators `AppContainer` already holds.
   *
   * ```
   * val viewModel: EditorViewModel = viewModel { setup.editorViewModel() }
   * ```
   */
  internal fun editorViewModel(): EditorViewModel = EditorViewModel(
    notebookId = notebookId,
    ports = editorPorts(),
    app = editorApp(),
    openDocuments = openDocuments,
    notebookExecutions = notebookExecutions,
    opening = opening,
  )

  private fun editorPorts(): EnteredSpacePorts = EnteredSpacePorts(
    workspace = EnteredWorkspacePorts(
      notebookRepository = notebookRepository,
      workspaceRepository = workspaceRepository,
      workspaceFiles = workspaceFiles,
      workspaceWatcher = workspaceWatcher,
    ),
    execution = EnteredExecutionPorts(
      space = space,
      kernelGateway = kernelGateway,
      kernelSessions = kernelSessions,
      kernelSpecs = kernelSpecs,
      kernelDebugger = kernelDebugger,
      notebookExporter = notebookExporter,
    ),
  )

  private fun editorApp(): EditorAppEnvironment = EditorAppEnvironment(
    applicationScope = applicationScope,
    runtime = AppRuntimePorts(
      languageServer = languageServer,
      languageServerClients = languageServerClients,
    ),
    settings = AppSettingsPorts(editorSettings = editorSettingsRepository),
    platform = AppPlatformPorts(wheelIndex = wheelIndex),
    activeCellRuns = activeCellRuns,
    notebookBreakpoints = notebookBreakpoints,
  )
}
