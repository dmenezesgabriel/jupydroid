package com.jupydroid.app.ui.explorer

import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.Space
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Creating from the browser: a file and a folder in the directory being browsed, and a
 * notebook recording the entered Space's default kernel.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerCreateTest : ExplorerViewModelFixture() {
  /**
   * A new file appears in the directory being browsed, named the way the server names one.
   *
   * `_createNew` passes `path: this.model.path` - the directory the browser is *showing*
   * (`packages/filebrowser/src/browser.ts:558-566`) - so creating while inside `reports/` creates
   * inside `reports/`, not at the root.
   */
  @Test
  fun creatingAFileCreatesItInTheDirectoryBeingBrowsed() = runTest {
    given("reports/keep.txt")
    val viewModel = explorer()
    viewModel.open(viewModel.uiState.value.entries.single())

    viewModel.create(NewItem.PYTHON_FILE)

    assertTrue("untitled.py" in viewModel.uiState.value.entries.map { it.name })
    assertTrue(File(temp.root, "reports/untitled.py").exists())
  }

  @Test
  fun creatingAFolderShowsItStraightAway() = runTest {
    given("keep.txt")
    val viewModel = explorer()

    viewModel.create(NewItem.FOLDER)

    assertTrue("Untitled Folder" in viewModel.uiState.value.entries.map { it.name })
  }

  /**
   * A new notebook is a *valid* notebook, not an empty file with an `.ipynb` name.
   *
   * Which is why it does not go through `create` routing it to the workspace: `new_untitled` gives
   * `type: "notebook"` its own branch and the server writes nbformat into it
   * (`manager.py:605-607`), and an empty file would fail to load the moment it was opened.
   */
  @Test
  fun creatingANotebookProducesOneThatCanBeRead() = runTest {
    given("keep.txt")
    val notebooks = DiskNotebookRepository(temp.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
    val viewModel = explorer(notebooks)

    viewModel.create(NewItem.NOTEBOOK)

    assertTrue("Untitled.ipynb" in viewModel.uiState.value.entries.map { it.name })
    assertEquals("Untitled.ipynb", notebooks.readNotebook("Untitled.ipynb").id)
  }

  /**
   * A new notebook records the entered Space's default kernel, not a constant: JupyterLab's
   * `createNew` falls back to the server's own default (`jupyterlab@7f0e690
   * packages/notebook-extension/src/index.ts`). The Space here declares only `xpython`, so a
   * hardcoded `python3` cannot pass.
   */
  @Test
  fun aNewNotebookRecordsTheEnteredSpacesDefaultKernel() = runTest {
    val notebooks = DiskNotebookRepository(temp.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler))
    val thesis = Space("space-1", "Thesis", listOf(KernelSpec("xpython", "Python 3.13 (XPython)", "python")))
    val viewModel = explorer(notebooks, space = thesis)

    viewModel.create(NewItem.NOTEBOOK)

    assertEquals("xpython", notebooks.readNotebook("Untitled.ipynb").kernelId)
  }
}
