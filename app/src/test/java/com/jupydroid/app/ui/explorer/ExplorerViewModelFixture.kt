package com.jupydroid.app.ui.explorer

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.WorkspaceRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * What every explorer-view-model suite needs: the temporary workspace, the disk read on
 * the test dispatcher, and the view model wired to both.
 *
 * A base class rather than a function file because what is shared is stateful: the
 * temporary folder's rule, and the scheduler every read is pinned to.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class ExplorerViewModelFixture {
  @get:Rule val dispatcher = MainDispatcherRule()

  @get:Rule val temp = TemporaryFolder()

  /**
   * The repository is given the *test* dispatcher, or nothing here waits for it.
   *
   * `DiskWorkspaceRepository` reads on `Dispatchers.IO`, and the ViewModel lists from `init`. On a
   * real IO dispatcher that coroutine suspends onto another thread and the test body races past
   * it, seeing an empty listing - which is exactly what every case here first reported.
   */
  internal fun TestScope.explorer(
    notebooks: NotebookRepository =
      DiskNotebookRepository(temp.root, ioDispatcher = UnconfinedTestDispatcher(testScheduler)),
    workspace: WorkspaceRepository = disk(),
    space: Space = BASE_SPACE,
  ) = ExplorerViewModel(
    workspace,
    DiskWorkspaceFiles(temp.root, UnconfinedTestDispatcher(testScheduler)),
    notebooks,
    FakeKernelSpecs(),
    space,
  )

  internal fun TestScope.disk() = DiskWorkspaceRepository(temp.root, UnconfinedTestDispatcher(testScheduler))

  internal fun given(vararg paths: String) {
    paths.forEach { path ->
      val file = File(temp.root, path)
      val directory = file.parentFile
      directory?.mkdirs()
      when (path.endsWith("/")) {
        true -> file.mkdirs()
        false -> file.writeText("x")
      }
    }
  }
}
