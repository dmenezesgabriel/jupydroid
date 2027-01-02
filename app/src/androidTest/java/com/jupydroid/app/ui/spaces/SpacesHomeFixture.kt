package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import com.jupydroid.app.domain.model.defaultSpaceConfig
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceSizes
import com.jupydroid.app.theme.JupydroidTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Rule
import java.time.Instant

/**
 * What every Spaces-home suite needs: the home over a fake repository, the acts it
 * records, and the three doubles a held or half-done act is stated on.
 *
 * A base class rather than a function file because what is shared is stateful: the
 * composition rule, the model, and the repository behind it.
 */
open class SpacesHomeFixture {
  @get:Rule val compose = createComposeRule()

  /** The dialog's button, not its title - both say "Delete" (`ExplorerScreenFixture.confirmDelete`). */
  internal fun confirmDelete() = compose.onAllNodesWithText("Delete").filterToOne(hasClickAction()).performClick()

  /**
   * Every id this screen can draw weighs [SIZE_BYTES]: base, Thesis, and the id a create mints from
   * them - a refused read would put a message on the screen no test here is about.
   */
  internal fun show(
    repository: SpaceRepository,
    servers: FakeSpaceServers = FakeSpaceServers(),
    onOpen: (String) -> Unit = {},
    environments: SpaceEnvironments =
      FakeSpaceEnvironments(mapOf(BASE_SPACE.id to emptyList(), thesis.id to emptyList())),
    sizes: SpaceSizes = DEFAULT_SIZES,
  ): SpacesViewModel {
    val kernelSpecs = FakeKernelSpecs()
    val shell = FakeSpaceShell()
    val scripts = FakeInstallScripts()
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    val setup = SpacesHomeScreenSetup(
      spaceRepository = repository,
      spaceServers = servers,
      spaceEnvironments = environments,
      stoppedKernelSpecs = kernelSpecs,
      spaceSizes = sizes,
      spaceShell = shell,
      installScripts = scripts,
    )
    val models = homeModels(model, shell, scripts)
    setHomeContent(setup, models, onOpen)
    compose.waitUntil(TIMEOUT_MILLIS) { model.uiState.value.spaces.isNotEmpty() }
    return model
  }

  private fun homeModels(viewModel: SpacesViewModel, shell: FakeSpaceShell, scripts: FakeInstallScripts) =
    SpacesHomeViewModels(
      viewModel = viewModel,
      harnessesViewModel = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG),
      shellsViewModel = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG),
      toolsViewModel = CatalogInstallsViewModel(shell, scripts, TERMINAL_TOOL_CATALOG),
      pendingRestoreViewModel = PendingRestoreViewModel(shell),
    )

  private fun setHomeContent(setup: SpacesHomeScreenSetup, models: SpacesHomeViewModels, onOpen: (String) -> Unit) {
    compose.setContent {
      JupydroidTheme {
        SpacesHomeScreen(setup = setup, onOpen = onOpen, models = models)
      }
    }
  }

  /** The panel's state in one link, so a test reads a property instead of a chain of three. */
  internal fun panelOf(model: SpacesViewModel): SpacesPanelState {
    val ui = model.uiState
    return ui.value
  }

  internal companion object {
    const val THESIS = "Thesis"

    /** What every row this screen draws was read to weigh - one gibibyte, the broadest unit it shows. */
    const val SIZE_BYTES = 1L shl 30
    const val SIZE_TEXT = "1.0 GB"

    /** The id a create from base and Thesis mints (`nextSpaceId`). */
    const val CREATED_ID = "space-2"
    val openBase = "Open ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val openThesis = "Open $THESIS (space-1)"
    val runBase = "Run ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val stopBase = "Stop ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val settingsBase = "Settings ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val settingsThesis = "Settings $THESIS (space-1)"
    const val TIMEOUT_MILLIS = 5_000L
    val base: SpaceConfig = defaultSpaceConfig(BASE_SPACE.id, Instant.EPOCH)
    val thesis = SpaceConfig(id = "space-1", name = THESIS, created = Instant.EPOCH)

    /** Every id this screen can draw, all weighing [SIZE_BYTES]. */
    val DEFAULT_SIZES = FakeSpaceSizes(
      mapOf(BASE_SPACE.id to SIZE_BYTES, thesis.id to SIZE_BYTES, CREATED_ID to SIZE_BYTES),
    )
  }
}

/** Holds every `create` and `delete` until [release] completes, so a test can look at the home mid-act. */
internal class GatedSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    release.await()
    return fake.create(name, onProgress)
  }

  override suspend fun delete(id: String) {
    release.await()
    fake.delete(id)
  }
}

/** Reports a half-done copy, then holds until [release] - a create caught mid-copy. */
internal class CopyingSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    onProgress(0.5f)
    release.await()
    return fake.create(name, onProgress)
  }
}

/** A read that lands only when [release] completes, so a test can look at a row before its figure does. */
internal class HeldSpaceSizes(private val bytes: Long = 1L shl 30) : SpaceSizes {
  private val gate = CompletableDeferred<Unit>()

  /** Lets every held read land - the moment a test stopped looking at the row without a figure. */
  fun release() {
    gate.complete(Unit)
  }

  override suspend fun bytesOf(spaceId: String): Long {
    gate.await()
    return bytes
  }
}
