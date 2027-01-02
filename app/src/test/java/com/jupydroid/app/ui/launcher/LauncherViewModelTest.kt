package com.jupydroid.app.ui.launcher

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeTerminalGateway
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.di.EnteredExecutionPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelSpecModels
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.SessionType
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.ui.editor.RecordingKernelGateway
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * What a launcher card does when tapped - the reference's `commands.execute(item.command,
 * {cwd: launcher.cwd})` (`packages/launcher/src/widget.tsx:173,255`). The real repositories are
 * Disk ones over a [TemporaryFolder], so "created in the browsed directory" is asserted by the
 * file actually being there, not by a fake's own record of it.
 */
@kotlinx.coroutines.ExperimentalCoroutinesApi
class LauncherViewModelTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @get:Rule val workspace = TemporaryFolder()

  private data class LauncherFixture(
    val notebookRepository: NotebookRepository? = null,
    val workspaceFiles: WorkspaceFiles? = null,
    val terminalGateway: FakeTerminalGateway = FakeTerminalGateway(),
    val kernelGateway: RecordingKernelGateway = RecordingKernelGateway(),
    val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
    val space: Space = BASE_SPACE,
    // `Private.count`'s process-global counter, per-test here - the numbering assertions want a
    // sequence no other test in this JVM has advanced.
    val consoleOrdinal: (() -> Int)? = null,
  )

  private fun TestScope.viewModel(fixture: LauncherFixture = LauncherFixture()): LauncherViewModel = LauncherViewModel(
    EnteredSpacePorts(
      workspace =
      EnteredWorkspacePorts(
        notebookRepository = fixture.notebooks(this),
        workspaceFiles = fixture.workspaceFiles(this),
      ),
      execution =
      EnteredExecutionPorts(
        space = fixture.space,
        kernelGateway = fixture.kernelGateway,
        kernelSpecs = fixture.kernelSpecs,
        terminalGateway = fixture.terminalGateway,
      ),
    ),
    fixture.consoleOrdinal ?: countingOrdinal(),
  ).also { advanceUntilIdle() }

  private fun LauncherFixture.notebooks(scope: TestScope): NotebookRepository = notebookRepository
    ?: DiskNotebookRepository(workspace.root, ioDispatcher = UnconfinedTestDispatcher(scope.testScheduler))

  private fun LauncherFixture.workspaceFiles(scope: TestScope): WorkspaceFiles =
    workspaceFiles ?: DiskWorkspaceFiles(workspace.root, UnconfinedTestDispatcher(scope.testScheduler))

  private fun countingOrdinal(): () -> Int {
    var next = 0
    return { ++next }
  }

  /**
   * The card a tap would land on - read off the ViewModel's own `items`, the list the screen
   * draws, rather than rebuilt beside it. [kernelName] picks among a command's per-kernel cards.
   */
  private fun card(viewModel: LauncherViewModel, command: LauncherCommand, kernelName: String? = null): LauncherItem =
    viewModel.items.value.single {
      it.command == command && (kernelName == null || it.kernel?.name == kernelName)
    }

  @Test
  fun launchingTheNotebookCardCreatesANotebookInTheBrowsedDirectory() = runTest {
    workspace.newFolder("reports")
    val viewModel = viewModel()
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_NOTEBOOK), "reports") { launched = it }
    advanceUntilIdle()

    assertEquals(LaunchedDocument.CreatedNotebook("reports/Untitled.ipynb"), launched)
    assertTrue(File(workspace.root, "reports/Untitled.ipynb").exists())
  }

  @Test
  fun launchingANotebookAtTheRootJoinsNoDirectory() = runTest {
    val viewModel = viewModel()
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_NOTEBOOK), "") { launched = it }
    advanceUntilIdle()

    assertEquals(LaunchedDocument.CreatedNotebook("Untitled.ipynb"), launched)
    assertTrue(File(workspace.root, "Untitled.ipynb").exists())
  }

  /** The card records the entered Space's default kernel; Thesis declares only `xpython`, so a constant cannot pass. */
  @Test
  fun launchingANotebookRecordsTheEnteredSpacesDefaultKernel() = runTest {
    val notebooks = DiskNotebookRepository(workspace.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
    val thesis = Space("space-1", "Thesis", listOf(KernelSpec("xpython", "Python 3.13 (XPython)", "python")))
    val viewModel = viewModel(LauncherFixture(notebookRepository = notebooks, space = thesis))

    viewModel.launch(card(viewModel, LauncherCommand.NEW_NOTEBOOK), "") {}
    advanceUntilIdle()

    assertEquals("xpython", notebooks.readNotebook("Untitled.ipynb").kernelId)
  }

  @Test
  fun theThreeFileCardsCreateTheirOwnExtensionInTheBrowsedDirectory() = runTest {
    workspace.newFolder("reports")
    val viewModel = viewModel()
    val launched = mutableListOf<LaunchedDocument>()
    val creates = mapOf(
      LauncherCommand.NEW_TEXT_FILE to "untitled.txt",
      LauncherCommand.NEW_MARKDOWN_FILE to "untitled.md",
      LauncherCommand.NEW_PYTHON_FILE to "untitled.py",
    )

    creates.forEach { (command, name) ->
      assertFileCardCreatesItsFile(viewModel, command, name, launched)
    }

    assertEquals(
      creates.values.map { LaunchedDocument.CreatedFile("reports/$it") },
      launched,
    )
  }

  /** Taps one file card in "reports", then reads back the file on disk and the document it announced. */
  private fun TestScope.assertFileCardCreatesItsFile(
    viewModel: LauncherViewModel,
    command: LauncherCommand,
    name: String,
    launched: MutableList<LaunchedDocument>,
  ) {
    viewModel.launch(card(viewModel, command), "reports") { launched += it }
    advanceUntilIdle()

    assertTrue(File(workspace.root, "reports/$name").exists())
  }

  @Test
  fun launchingTheTerminalCardOpensAShellAtTheBrowsedDirectory() = runTest {
    val terminalGateway = FakeTerminalGateway()
    val viewModel = viewModel(LauncherFixture(terminalGateway = terminalGateway))
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_TERMINAL), "reports") { launched = it }
    advanceUntilIdle()

    assertEquals(listOf("reports"), terminalGateway.openedIn)
    assertEquals(LaunchedDocument.OpenedTerminal("1"), launched)
  }

  /** An empty cwd is the workspace root, which `terminalGateway.open` spells as null. */
  @Test
  fun launchingTheTerminalCardAtTheRootOpensAShellWithoutACwd() = runTest {
    val terminalGateway = FakeTerminalGateway()
    val viewModel = viewModel(LauncherFixture(terminalGateway = terminalGateway))

    viewModel.launch(card(viewModel, LauncherCommand.NEW_TERMINAL), "") {}
    advanceUntilIdle()

    assertEquals(listOf(null), terminalGateway.openedIn)
  }

  /**
   * The console card mints its own kernel session - the reference's `console:create` gives the
   * console a fresh `SessionContext` at `PathExt.join(basePath, 'console-<count>-<uuid>')` and
   * titles it `Console <count>` (`packages/console/src/panel.ts:58-70`), and the kernel is
   * connected at create time (`sessionContext.initialize()`), not on the first submission.
   */
  @Test
  fun launchingTheConsoleCardMintsAndOpensItsOwnSession() = runTest {
    val kernelGateway = RecordingKernelGateway()
    val viewModel = viewModel(LauncherFixture(kernelGateway = kernelGateway))
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE), "reports") { launched = it }
    advanceUntilIdle()

    val console = launched as LaunchedDocument.CreatedConsole
    assertTrue("path ${console.path} wants reports/console-1-<uuid>", console.path.startsWith("reports/console-1-"))
    assertEquals("Console 1", console.title)
    assertEquals(1, kernelGateway.connectCount)
    assertEquals(listOf(console.path), kernelGateway.connectedPaths)
    assertNotNull(console.session.opened)
  }

  /**
   * The minted session declares its kind on the POST: `SessionContext({type: 'console'})`
   * (`packages/console/src/panel.ts:71`), not the `"file"` the extension rule derives for a
   * suffixless `console-<count>-<uuid>` path. `running:kernel-open-session` reads the field to
   * pick `console:open` over `docmanager:open`, so a console minted `file` could never be
   * reached as one - its Running-panel row opened a file editor on a path that is not a file.
   */
  @Test
  fun launchingTheConsoleCardDeclaresItsSessionAConsole() = runTest {
    val kernelGateway = RecordingKernelGateway()
    val viewModel = viewModel(LauncherFixture(kernelGateway = kernelGateway))

    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE), "") {}
    advanceUntilIdle()

    assertEquals(listOf(SessionType.CONSOLE), kernelGateway.connectedSessionTypes)
  }

  /** A console minted inside an entered Space runs on that Space's kernel, not base's. */
  @Test
  fun theConsoleCardMintsOnTheEnteredSpace() = runTest {
    val viewModel =
      viewModel(LauncherFixture(space = Space(id = "space-1", name = "Thesis", kernels = BASE_SPACE.kernels)))
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE), "") { launched = it }
    advanceUntilIdle()

    assertEquals("space-1", (launched as LaunchedDocument.CreatedConsole).session.opened?.spaceId)
  }

  /** `Private.count` (`panel.ts:332`) is a counter, not a random suffix: each mint numbers up. */
  @Test
  fun aSecondConsoleCardMintNumbersUp() = runTest {
    val viewModel = viewModel()
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE), "") { launched = it }
    advanceUntilIdle()
    val first = launched as LaunchedDocument.CreatedConsole
    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE), "") { launched = it }
    advanceUntilIdle()
    val second = launched as LaunchedDocument.CreatedConsole

    assertTrue("path ${first.path} wants console-1-<uuid>", first.path.startsWith("console-1-"))
    assertTrue("path ${second.path} wants console-2-<uuid>", second.path.startsWith("console-2-"))
    assertEquals("Console 2", second.title)
  }

  /**
   * The reference's `_pending` flag (`packages/launcher/src/widget.tsx:254-260`): a launch in
   * flight swallows further taps until it settles - the card container never re-fires.
   */
  @Test
  fun aSecondLaunchWhileOneIsPendingDoesNothing() = runTest {
    val gate = CompletableDeferred<Unit>()
    val blocked = GatedNotebookRepository(
      DiskNotebookRepository(workspace.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler)),
      gate,
    )
    val countingFiles = CountingWorkspaceFiles()
    val viewModel = viewModel(LauncherFixture(notebookRepository = blocked, workspaceFiles = countingFiles))
    val launched = mutableListOf<LaunchedDocument>()

    viewModel.launch(card(viewModel, LauncherCommand.NEW_NOTEBOOK), "") { launched += it }
    runCurrent()
    assertTrue(viewModel.pending.value)

    viewModel.launch(card(viewModel, LauncherCommand.NEW_TEXT_FILE), "") { launched += it }
    runCurrent()
    assertEquals(0, countingFiles.createFileCalls)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(listOf(LaunchedDocument.CreatedNotebook("Untitled.ipynb")), launched)
    assertEquals(false, viewModel.pending.value)
  }

  /** A failed create surfaces - the reference's `showErrorMessage` - rather than vanishing. */
  @Test
  fun aFailedLaunchSurfacesTheError() = runTest {
    val viewModel = viewModel(LauncherFixture(workspaceFiles = FakeWorkspaceFiles()))

    viewModel.launch(card(viewModel, LauncherCommand.NEW_TEXT_FILE), "") {}
    advanceUntilIdle()

    assertNotNull(viewModel.error.value)
    assertEquals(false, viewModel.pending.value)
  }

  @Test
  fun dismissingAnErrorClearsIt() = runTest {
    val viewModel = viewModel(LauncherFixture(workspaceFiles = FakeWorkspaceFiles()))

    viewModel.launch(card(viewModel, LauncherCommand.NEW_TEXT_FILE), "") {}
    advanceUntilIdle()
    viewModel.dismissError()

    assertNull(viewModel.error.value)
  }

  /** A Space whose catalogue lists a second kernel - an env's spec beside `python3`. */
  private fun twoKernelCatalogue() = KernelSpecModels(
    default = "python3",
    specs = listOf(
      KernelSpec("python3", "Python 3", "python"),
      KernelSpec("proj-a-.venv", "Python (proj-a/.venv)", "python"),
    ),
  )

  /**
   * A card per kernelspec is the reference's own launcher shape
   * (`notebook-extension/src/index.ts:2589-2608`): the env's card creates the notebook already
   * recording *its* spec, not the Space's default - the picker's job done at create time.
   */
  @Test
  fun aKernelsNotebookCardRecordsThatKernel() = runTest {
    val notebooks = DiskNotebookRepository(workspace.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
    val viewModel = viewModel(
      LauncherFixture(
        notebookRepository = notebooks,
        kernelSpecs = FakeKernelSpecs(twoKernelCatalogue()),
      ),
    )

    viewModel.launch(card(viewModel, LauncherCommand.NEW_NOTEBOOK, "proj-a-.venv"), "") {}
    advanceUntilIdle()

    assertEquals("proj-a-.venv", notebooks.readNotebook("Untitled.ipynb").kernelId)
  }

  /**
   * The console card's kernel is the card's own spec - the console's `SessionContext` gets
   * `kernelPreference: {name}` the way `console:create`'s args carry it
   * (`console-extension/src/index.ts:408`).
   */
  @Test
  fun aKernelsConsoleCardConnectsOnThatKernel() = runTest {
    val kernelGateway = RecordingKernelGateway()
    val viewModel = viewModel(
      LauncherFixture(
        kernelGateway = kernelGateway,
        kernelSpecs = FakeKernelSpecs(twoKernelCatalogue()),
      ),
    )
    var launched: LaunchedDocument? = null

    viewModel.launch(card(viewModel, LauncherCommand.NEW_CONSOLE, "proj-a-.venv"), "") { launched = it }
    advanceUntilIdle()

    val console = launched as LaunchedDocument.CreatedConsole
    assertEquals("proj-a-.venv", console.session.opened?.kernelName)
    assertEquals(1, kernelGateway.connectCount)
  }

  /** What the screen draws: a card per spec per kernel section, then the utility cards. */
  @Test
  fun itemsListsACardPerKernelThenTheUtilityCards() = runTest {
    val viewModel = viewModel(LauncherFixture(kernelSpecs = FakeKernelSpecs(twoKernelCatalogue())))

    assertEquals(
      listOf(
        "launcher-card-NEW_NOTEBOOK-python3",
        "launcher-card-NEW_NOTEBOOK-proj-a-.venv",
        "launcher-card-NEW_CONSOLE-python3",
        "launcher-card-NEW_CONSOLE-proj-a-.venv",
        "launcher-card-NEW_TERMINAL",
        "launcher-card-NEW_TEXT_FILE",
        "launcher-card-NEW_MARKDOWN_FILE",
        "launcher-card-NEW_PYTHON_FILE",
      ),
      viewModel.items.value.map { it.testTag },
    )
  }

  /**
   * A catalogue that cannot be read - a stopped Space's disk gone sideways - still lists the
   * Space's declared kernels rather than leaving a blank launcher, the same answer
   * `FakeKernelSpecs` gives a device that cannot run at all.
   */
  @Test
  fun anUnreadableCatalogueFallsBackToTheSpacesDeclaredKernels() = runTest {
    val viewModel = viewModel(LauncherFixture(kernelSpecs = RefusingKernelSpecs()))

    assertEquals(
      listOf(
        "launcher-card-NEW_NOTEBOOK-python3",
        "launcher-card-NEW_CONSOLE-python3",
        "launcher-card-NEW_TERMINAL",
        "launcher-card-NEW_TEXT_FILE",
        "launcher-card-NEW_MARKDOWN_FILE",
        "launcher-card-NEW_PYTHON_FILE",
      ),
      viewModel.items.value.map { it.testTag },
    )
  }
}

/** A catalogue read that always fails, for the launcher's fallback path. */
private class RefusingKernelSpecs : KernelSpecs {
  override suspend fun specs(space: Space): KernelSpecModels =
    throw IOException("kernelspecs unreadable for Space '${space.id}'")
}

/**
 * A [NotebookRepository] whose create suspends on [gate] - the named fake a "still in flight"
 * launch needs, since the disk repository answers faster than a second tap can be asked.
 */
private class GatedNotebookRepository(private val delegate: NotebookRepository, val gate: CompletableDeferred<Unit>) :
  NotebookRepository by delegate {
  override suspend fun createNotebook(title: String, kernel: KernelSpec) =
    delegate.createNotebook(title, kernel).also { gate.await() }
}

/** Counts creates so "the second tap never asked" is asserted, not assumed. */
private class CountingWorkspaceFiles : WorkspaceFiles by FakeWorkspaceFiles() {
  var createFileCalls = 0
    private set

  override suspend fun createFile(directory: String, extension: String): String {
    createFileCalls++
    return "${directory}untitled.$extension".removePrefix("/")
  }
}
