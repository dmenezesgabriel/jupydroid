package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * The five view models the Spaces home screen is handed travel as one value.
 *
 * [SpacesHomeScreen]'s view models stay injectable for a test that drives one itself, and the
 * holder keeps them in a single argument beside the setup, the act and the modifier (ADR-0245,
 * ADR-0241).
 *
 * ```
 * SpacesHomeScreen(setup = …, onOpen = { … }, models = SpacesHomeViewModels(viewModel = model, …))
 * ```
 */
class SpacesHomeViewModelsTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun theSameModelsTwiceAreOneValue() {
    val models = models()
    val rebuilt = models(
      viewModel = models.viewModel,
      harnessesViewModel = models.harnessesViewModel,
      shellsViewModel = models.shellsViewModel,
      toolsViewModel = models.toolsViewModel,
      pendingRestoreViewModel = models.pendingRestoreViewModel,
    )

    assertEquals(models, rebuilt)
    assertEquals(models.hashCode(), rebuilt.hashCode())
  }

  /** Each view model is a fact of its own, not something the holder averages away. */
  @Test
  fun anotherViewModelIsAnotherHolder() {
    val models = models()
    assertNotEquals(models, models(viewModel = freshModels().viewModel))
    assertNotEquals(models, models(harnessesViewModel = freshModels().harnessesViewModel))
    assertNotEquals(models, models(shellsViewModel = freshModels().shellsViewModel))
    assertNotEquals(models, models(toolsViewModel = freshModels().toolsViewModel))
    assertNotEquals(models, models(pendingRestoreViewModel = freshModels().pendingRestoreViewModel))
  }

  private fun models(
    viewModel: SpacesViewModel = fresh.viewModel,
    harnessesViewModel: CatalogInstallsViewModel = fresh.harnessesViewModel,
    shellsViewModel: CatalogInstallsViewModel = fresh.shellsViewModel,
    toolsViewModel: CatalogInstallsViewModel = fresh.toolsViewModel,
    pendingRestoreViewModel: PendingRestoreViewModel = fresh.pendingRestoreViewModel,
  ) = SpacesHomeViewModels(
    viewModel,
    harnessesViewModel,
    shellsViewModel,
    toolsViewModel,
    pendingRestoreViewModel,
  )

  private fun freshModels(): SpacesHomeViewModels {
    val repository = FakeSpaceRepository()
    val servers = FakeSpaceServers()
    val environments = FakeSpaceEnvironments(emptyMap())
    val kernelSpecs = FakeKernelSpecs()
    val sizes = FakeSpaceSizes(emptyMap())
    val shell = FakeSpaceShell()
    val scripts = FakeInstallScripts()
    return SpacesHomeViewModels(
      viewModel = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes),
      harnessesViewModel = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG),
      shellsViewModel = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG),
      toolsViewModel = CatalogInstallsViewModel(shell, scripts, TERMINAL_TOOL_CATALOG),
      pendingRestoreViewModel = PendingRestoreViewModel(shell),
    )
  }

  private val fresh = freshModels()
}
