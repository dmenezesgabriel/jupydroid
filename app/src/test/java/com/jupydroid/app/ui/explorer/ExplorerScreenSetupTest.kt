package com.jupydroid.app.ui.explorer

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeExplorerSettingsRepository
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeRecentDocumentsRepository
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.RecentDocument
import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import com.jupydroid.app.domain.port.RecentDocumentsRepository
import com.jupydroid.app.domain.port.WorkspaceRepository
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/**
 * The browser's collaborators are one value, and the two view models that setup builds are the ones
 * on those collaborators (ADR-0241). [ExplorerScreen] builds them through the setup, so a
 * collaborator the view model gains is added in one file.
 */
class ExplorerScreenSetupTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val workspace = FakeWorkspaceRepository()
  private val files = FakeWorkspaceFiles()
  private val notebooks = FakeNotebookRepository()
  private val kernelSpecs = FakeKernelSpecs()
  private val recentsRepository = FakeRecentDocumentsRepository()
  private val settings = FakeExplorerSettingsRepository()

  @Test
  fun theSameCollaboratorsTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A browser over other recents is another browser: the setup's collaborators are its value. */
  @Test
  fun aDifferentCollaboratorIsADifferentValue() {
    assertNotEquals(setup(), setup(recentDocuments = FakeRecentDocumentsRepository()))
  }

  @Test
  fun theExplorerListsThroughTheSetupsWorkspace() {
    val notes = WorkspaceEntry("notes.txt", "notes.txt", WorkspaceEntryKind.FILE, Instant.EPOCH)
    val workspace = FakeWorkspaceRepository(entriesByPath = mapOf("" to listOf(notes)))

    val viewModel = setup(workspaceRepository = workspace).explorerViewModel()

    val entries = currentOf(viewModel.uiState).entries
    assertEquals(listOf("notes.txt"), entries.map { it.name })
  }

  @Test
  fun theRecentsSectionShowsTheSetupsRecents() {
    val document = RecentDocument("analysis.ipynb", WorkspaceEntryKind.FILE)
    val recents = FakeRecentDocumentsRepository(listOf(document))

    val viewModel = setup(recentDocuments = recents).recentsViewModel()

    val documents = currentOf(viewModel.uiState).documents
    assertEquals(listOf(document), documents)
  }

  private fun setup(
    workspaceRepository: WorkspaceRepository = workspace,
    recentDocuments: RecentDocumentsRepository = recentsRepository,
  ) = ExplorerScreenSetup(
    workspaceRepository = workspaceRepository,
    workspaceFiles = files,
    notebookRepository = notebooks,
    kernelSpecs = kernelSpecs,
    space = BASE_SPACE,
    recentDocuments = recentDocuments,
    explorerSettings = settings,
  )
}

/** The flow's current value, read without a chain so each assertion above names one link. */
private fun <T> currentOf(flow: StateFlow<T>): T = flow.value
