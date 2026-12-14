package com.jupydroid.app.ui.editor

import com.jupydroid.app.OpenDebugStack
import com.jupydroid.app.OpenDocumentOutline
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.OpenNotebookCells
import com.jupydroid.app.data.fake.FakeDocumentSharer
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
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.model.NotebookBreakpoints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one notebook entry is built from is one value when the same entry is wired twice.
 *
 * [EditorScreen] was told thirty-eight things, and twenty-seven of them are its dependency set:
 * the notebook it opens, the ports its `EditorViewModel` is made of, and the four values the screen
 * draws or publishes with. They travel as [EditorScreenSetup] (ADR-0239, ADR-0241), and the
 * screen's acts as [EditorScreenAsks], because the two change for different reasons - a new port
 * does not arrive with a new act.
 *
 * ```
 * EditorScreen(setup = EditorScreenSetup(notebookId = "nb-1", …), asks = EditorScreenAsks(…))
 * ```
 */
class EditorScreenSetupTest {
  @Test
  fun theSameDependenciesTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The id is what the screen's `EditorViewModel` is keyed on, so another notebook is another
   * entry - a setup that dropped it would hand the second tab the first one's document.
   */
  @Test
  fun anotherNotebookIsAnotherSetup() {
    assertNotEquals(setup(), setup(notebookId = "nb-2"))
  }

  /**
   * Which of the notebook's opens this tab is rides here rather than in the navigation key, and it
   * is what a retained run is looked up by - see [EditorViewModel]'s `executionKey`.
   */
  @Test
  fun anotherOpeningOfTheSameNotebookIsAnotherSetup() {
    assertNotEquals(setup(), setup(opening = 1))
  }

  /**
   * A search result the entry was opened to land on is the one part of the setup that arrives
   * after the entry is built, and the effect that consumes it is keyed on it.
   */
  @Test
  fun aSearchResultToLandOnIsAnotherSetup() {
    assertNotEquals(setup(), setup(reveal = MatchedLine(line = 1, text = "print(cat)", range = 6..8)))
  }

  /**
   * Whether a browser stands beside the notebook decides the debugger's bottom bar, so the pane
   * count is part of what the screen is built with rather than a fact it could read itself.
   */
  @Test
  fun aSecondPaneIsAnotherSetup() {
    assertNotEquals(setup(), setup(twoPane = true))
  }

  /**
   * The twenty-seven values one notebook entry hands its screen, rebuilt from the same references -
   * which is the rule a caller that needs the value to compare equal follows: every field, because a
   * field left at its default is a fresh instance at each construction.
   */
  private fun setup(
    notebookId: String = NOTEBOOK_ID,
    opening: Int = 0,
    twoPane: Boolean = false,
    reveal: MatchedLine? = null,
  ) = EditorScreenSetup(
    notebookId = notebookId, notebookRepository = repository,
    workspaceRepository = workspaceRepository, workspaceWatcher = workspaceWatcher,
    workspaceFiles = workspaceFiles, kernelGateway = kernelGateway,
    kernelDebugger = kernelDebugger, languageServer = languageServer,
    languageServerClients = languageServerClients, kernelSessions = kernelSessions,
    kernelSpecs = kernelSpecs, space = BASE_SPACE,
    notebookExporter = notebookExporter, documentSharer = documentSharer,
    applicationScope = scope, activeCellRuns = activeCellRuns,
    editorSettingsRepository = settingsRepository, outline = outline,
    debugPanel = debugPanel, notebookCells = notebookCells,
    openDocuments = openDocuments, notebookBreakpoints = breakpoints,
    notebookExecutions = executions, opening = opening,
    wheelIndex = wheelIndex, twoPane = twoPane,
    reveal = reveal,
  )

  private val repository = FakeNotebookRepository()
  private val workspaceRepository = FakeWorkspaceRepository()
  private val workspaceWatcher = FakeWorkspaceWatcher()
  private val workspaceFiles = FakeWorkspaceFiles()
  private val kernelGateway = FakeKernelGateway()
  private val kernelDebugger = FakeKernelDebugger()
  private val languageServer = FakeLanguageServerPort()
  private val languageServerClients = LanguageServerClients()
  private val kernelSessions = FakeKernelSessions()
  private val kernelSpecs = FakeKernelSpecs()

  // A scope nothing launches on: the setup carries the app's scope, and this test never runs work.
  private val scope = CoroutineScope(Job())
  private val notebookExporter = FakeNotebookExporter()
  private val documentSharer = FakeDocumentSharer()
  private val activeCellRuns = ActiveCellRuns()
  private val settingsRepository = FakeEditorSettingsRepository()
  private val outline = OpenDocumentOutline()
  private val debugPanel = OpenDebugStack()
  private val notebookCells = OpenNotebookCells()
  private val openDocuments = OpenDocuments()
  private val breakpoints = NotebookBreakpoints()
  private val executions = NotebookExecutions()
  private val wheelIndex = FakeWheelIndex()

  private companion object {
    const val NOTEBOOK_ID = "nb-1"
  }
}
