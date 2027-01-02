@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.data.fake.FakeKernelSessions
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeNotebookExporter
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeWheelIndex
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.data.fake.FakeWorkspaceWatcher
import com.jupydroid.app.di.AppPlatformPorts
import com.jupydroid.app.di.AppRuntimePorts
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.di.EnteredExecutionPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.model.Notebook
import com.jupydroid.app.domain.model.NotebookBreakpoints
import com.jupydroid.app.domain.model.Space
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

// The seeded notebook every editor test opens, and the view models they open it through.
//
// They live here rather than inside one test class because more than one suite needs them, and a
// copy per suite is how two of them end up disagreeing about what the fake does. The doubles they
// are wired with are `KernelGatewayDoubles`, `KernelDebuggerDoubles` and
// `NotebookRepositoryDoubles`.

internal val codeCell = Cell(id = "c1", kind = CellKind.CODE, source = "print(1)")

internal val markdownCell = Cell(id = "c2", kind = CellKind.MARKDOWN, source = "# heading")

internal val secondCodeCell = Cell(id = "c3", kind = CellKind.CODE, source = "print(2)")

internal val rawCell = Cell(id = "r1", kind = CellKind.RAW, source = "\\begin{equation}")

/**
 * The cells with the one named [cellId] passed through [change], every other cell untouched.
 *
 * ```
 * notebook.cells.withCellChanged("h2") { it.copy(headingCollapsed = true) }
 * ```
 */
internal fun List<Cell>.withCellChanged(cellId: String, change: (Cell) -> Cell): List<Cell> = map { cell ->
  when (cell.id == cellId) {
    true -> change(cell)
    false -> cell
  }
}

internal data class EditorSetup(
  val gateway: KernelGateway = FakeKernelGateway(),
  val cells: List<Cell> = listOf(codeCell),
  val repository: NotebookRepository = FakeNotebookRepository(),
  val workspace: WorkspaceRepository = FakeWorkspaceRepository(),
  // The six formats the shipped rootfs converts, which is what the fake offers by default - so a
  // case about the export picker sees the same rows a device does.
  val exporter: NotebookExporter = FakeNotebookExporter(),
  // The path the notebook lives at, which is its id. Overridden by the cases about
  // folders; "nb-1"/"Data" is kept as the default so the cases that predate them read unchanged.
  val notebookId: String = "nb-1",
  val title: String = "Data",
  // Only the cases about the idle backstop pass one; every other case ignores what it counts.
  val activeCellRuns: ActiveCellRuns = ActiveCellRuns(),
  // Only the cases about the open-document registry pass one; the rest never read it.
  val openDocuments: OpenDocuments = OpenDocuments(),
  // Only the cases about a breakpoint surviving a rebuilt ViewModel pass a shared one.
  val notebookBreakpoints: NotebookBreakpoints = NotebookBreakpoints(),
  // Only the cases about the debug-session handshake pass a RecordingKernelDebugger.
  val debugger: KernelDebugger = FakeKernelDebugger(),
  // Only the autosave cases pass one; every other case reads the defaults a settings file ships.
  val editorSettings: EditorSettingsRepository = FakeEditorSettingsRepository(),
  // Only the cases about a language-server ask pass one; the rest spawn nothing anyway.
  val languageServer: LanguageServerPort = FakeLanguageServerPort(),
  // Only the cases about the server's lifetime share one; every other case gets its own count.
  val languageServerClients: LanguageServerClients = LanguageServerClients(),
  // Only the "a session ended elsewhere" case passes one sharing the gateway's registry.
  val kernelSessions: KernelSessions = FakeKernelSessions(),
  // Only the kernel-choice cases pass one; the default answers the Space's own list.
  val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
  // The notebook as it was saved - kernel metadata included. Default builds a bare one so the
  // cases that predate kernelspec persistence read unchanged.
  val notebook: Notebook? = null,
  // Only the cases about an entered Space pass one; every other case runs in base.
  val space: Space = BASE_SPACE,
  // Only the cases about a file written outside the app announce on one.
  val watcher: WorkspaceWatcher = FakeWorkspaceWatcher(),
  // Only the cases about a rename or delete made beside the notebook announce on one.
  val files: WorkspaceFiles = FakeWorkspaceFiles(),
  // Only the cases about a %pip miss PyPI can explain pass one; the rest never ask the network.
  val wheelIndex: WheelIndex = FakeWheelIndex(),
  // Only the cases about a run outliving its screen pass one; the rest retain into their own.
  val notebookExecutions: NotebookExecutions = NotebookExecutions(),
)

// No collector: uiState is a StateFlow, so .value is current without one - and a collector that
// is never cancelled leaves runTest waiting on it.
internal fun TestScope.loadedEditor(fixture: EditorSetup = EditorSetup()): EditorViewModel {
  seedNotebook(fixture.repository, fixture.notebookId, fixture.title, fixture.cells, fixture.notebook)
  return EditorViewModel(
    notebookId = fixture.notebookId,
    ports = fixture.ports(),
    app = fixture.appEnvironment(this),
    openDocuments = fixture.openDocuments,
    notebookExecutions = fixture.notebookExecutions,
  ).also { advanceUntilIdle() }
}

private fun EditorSetup.ports(): EnteredSpacePorts = EnteredSpacePorts(
  workspace = workspacePorts(repository, workspace, files, watcher),
  execution =
  ExecutionFixture(space, gateway, kernelSessions, kernelSpecs, debugger, exporter).ports(),
)

private fun EditorSetup.appEnvironment(applicationScope: CoroutineScope): EditorAppEnvironment = EditorAppEnvironment(
  applicationScope = applicationScope,
  runtime = AppRuntimePorts(languageServer, languageServerClients),
  settings = AppSettingsPorts(editorSettings),
  platform = AppPlatformPorts(wheelIndex = wheelIndex),
  activeCellRuns = activeCellRuns,
  notebookBreakpoints = notebookBreakpoints,
)

private fun TestScope.seedNotebook(
  repository: NotebookRepository,
  notebookId: String,
  title: String,
  cells: List<Cell>,
  notebook: Notebook?,
) {
  launch { repository.saveNotebook(notebook ?: Notebook(notebookId, title, "python3", cells)) }
  advanceUntilIdle()
}

private fun workspacePorts(
  repository: NotebookRepository,
  workspace: WorkspaceRepository,
  files: WorkspaceFiles,
  watcher: WorkspaceWatcher,
): EnteredWorkspacePorts = EnteredWorkspacePorts(
  notebookRepository = repository,
  workspaceRepository = workspace,
  workspaceFiles = files,
  workspaceWatcher = watcher,
)

private data class ExecutionFixture(
  val space: Space,
  val gateway: KernelGateway,
  val kernelSessions: KernelSessions,
  val kernelSpecs: KernelSpecs,
  val debugger: KernelDebugger,
  val exporter: NotebookExporter,
) {
  fun ports(): EnteredExecutionPorts = EnteredExecutionPorts(
    space = space,
    kernelGateway = gateway,
    kernelSessions = kernelSessions,
    kernelSpecs = kernelSpecs,
    kernelDebugger = debugger,
    notebookExporter = exporter,
  )
}

/**
 * A notebook that loaded from a tree that then refused every write.
 *
 * Seeded through the plain repository and only *then* wrapped, because [loadedEditor] writes the
 * fixture with the repository it is handed - a refusing one would fail the seed rather than the
 * case.
 */
internal fun TestScope.editorWhoseWorkspaceWentAway(
  editorSettings: EditorSettingsRepository = FakeEditorSettingsRepository(),
): EditorViewModel {
  val readable = FakeNotebookRepository()
  launch { readable.saveNotebook(Notebook("nb-1", "Data", "python3", listOf(codeCell))) }
  advanceUntilIdle()
  val viewModel = EditorViewModel(
    notebookId = "nb-1",
    ports = vanishedPorts(readable),
    app = EditorAppEnvironment(
      applicationScope = this,
      settings = AppSettingsPorts(editorSettings = editorSettings),
      activeCellRuns = ActiveCellRuns(),
    ),
  )
  advanceUntilIdle()
  return viewModel
}

private fun vanishedPorts(readable: NotebookRepository): EnteredSpacePorts = EnteredSpacePorts(
  workspace = EnteredWorkspacePorts(
    notebookRepository = VanishedNotebookRepository(readable),
    workspaceRepository = FakeWorkspaceRepository(),
  ),
  execution = EnteredExecutionPorts(
    kernelGateway = FakeKernelGateway(),
    notebookExporter = FakeNotebookExporter(),
  ),
)
