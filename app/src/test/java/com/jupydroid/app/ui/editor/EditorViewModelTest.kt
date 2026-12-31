@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.data.fake.FakeNotebookExporter
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.di.EnteredExecutionPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EditorViewModelTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun uiState_loadsNotebookTitleAndCells() = runTest {
    val viewModel = loadedEditor()

    assertEquals("Data", viewModel.uiState.value.title)
    assertEquals(listOf("print(1)"), viewModel.uiState.value.cells.map { it.source })
    assertTrue(viewModel.uiState.value.loaded)
  }

  /**
   * **An opened notebook has an active cell, and it is the first.** `Notebook.activeCellIndex`
   * starts at `-1` and its setter clamps to `Math.max(newValue, 0)` once there are widgets
   * (`packages/notebook/src/widget.ts:1965-1974`), so the first `onCellInserted` of a load leaves
   * it at 0 - which is why the reference draws its active-cell bar on cell one before anything is
   * touched.
   *
   * Ours left it null until a field took focus, and the ranged runs are what made that visible:
   * `run-all-above` and `run-all-below` are head-relative, so on a freshly opened notebook both
   * rows were greyed with nothing to say why.
   */
  @Test
  fun uiState_makesTheFirstCellActiveOnLoad() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell, secondCodeCell)))

    assertEquals("c1", viewModel.uiState.value.selectedCellId)
    // Active, not *marked*: an anchor would put the selection bar up over a notebook nobody has
    // touched. `deselectAll` leaves `activeCellIndex` alone for the same reason (`widget.ts:2196`).
    assertFalse(viewModel.uiState.value.selecting)
    assertEquals(CellMode.COMMAND, viewModel.uiState.value.mode)
  }

  @Test
  fun uiState_reportsErrorForMissingNotebook() = runTest {
    val viewModel = missingNotebookEditor()
    val uiState = viewModel.uiState
    val collector = launch { uiState.collect() }
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.error?.contains("ghost") == true)
    collector.cancel()
  }

  private fun TestScope.missingNotebookEditor(): EditorViewModel = EditorViewModel(
    notebookId = "ghost",
    ports = EnteredSpacePorts(
      workspace = EnteredWorkspacePorts(
        notebookRepository = FakeNotebookRepository(),
        workspaceRepository = FakeWorkspaceRepository(),
      ),
      execution = EnteredExecutionPorts(
        kernelGateway = FakeKernelGateway(),
        notebookExporter = FakeNotebookExporter(),
      ),
    ),
    app = EditorAppEnvironment(
      applicationScope = this,
      activeCellRuns = ActiveCellRuns(),
    ),
  )

  @Test
  fun uiState_showsOutputsSavedByAPreviousSession() = runTest {
    val saved = codeCell.copy(
      outputs = listOf(CellOutput.Stream(StreamName.STDOUT, "from last time")),
      executionCount = 9,
    )
    val viewModel = loadedEditor(EditorSetup(cells = listOf(saved)))

    assertEquals(saved.outputs, viewModel.uiState.value.outputs["c1"])
    assertEquals(9, viewModel.uiState.value.executionCounts["c1"])
  }

  /**
   * JupyterLab's rule, and it lives at the view layer rather than at creation: when a model
   * with no cells is displayed it inserts a default one (`packages/notebook/src/widget.ts:606`).
   * One rule covers a new notebook, an imported one and the last cell being deleted.
   */
  @Test
  fun openingANotebookWithNoCellsGivesItOneToTypeIn() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = emptyList()))

    val cell = viewModel.uiState.value.cells.single()
    assertEquals(CellKind.CODE, cell.kind)
    assertEquals("", cell.source)
    assertTrue("the cell needs an id of its own", cell.id.isNotBlank())
  }

  /** Opening a notebook must not rewrite it: that would bump its timestamp and reorder Recents. */
  @Test
  fun openingANotebookWithNoCellsDoesNotWriteItBack() = runTest {
    val repository = FakeNotebookRepository()
    loadedEditor(EditorSetup(cells = emptyList(), repository = repository))
    advanceUntilIdle()

    assertTrue(repository.readNotebook("nb-1").cells.isEmpty())
  }

  @Test
  fun openingANotebookWithNoCellsIsNotAnEdit() = runTest {
    val viewModel = loadedEditor(EditorSetup(cells = emptyList()))
    val uiState = viewModel.uiState
    val state = uiState.value
    assertTrue("nothing was typed", !state.dirty)
  }

  // --- The cell-management half ---
}
