package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * What the Spaces home screen is built from is one value when the same dependencies are named twice.
 *
 * [SpacesHomeScreen] took fifteen parameters - these eight collaborators, its one act, its view
 * models and its frame's modifier - and the collaborators travel as [SpacesHomeScreenSetup] while
 * the act, the view models and the modifier stay parameters (ADR-0245, ADR-0241). The setup also
 * hides which members build each of the five view models, so the call site names each port once.
 *
 * ```
 * SpacesHomeScreen(setup = SpacesHomeScreenSetup(spaceRepository = …, …), onOpen = { … })
 * ```
 */
class SpacesHomeScreenSetupTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun theSameSetupTwiceIsOneValue() {
    val first = setup

    assertEquals(first, setup)
    assertEquals(first.hashCode(), setup.hashCode())
  }

  /** Each listing collaborator is part of what the screen is built from. */
  @Test
  fun anotherListingDependencyIsAnotherSetup() {
    assertNotEquals(setup, setup.copy(spaceRepository = FakeSpaceRepository()))
    assertNotEquals(setup, setup.copy(spaceServers = FakeSpaceServers()))
    assertNotEquals(setup, setup.copy(spaceEnvironments = FakeSpaceEnvironments(emptyMap())))
  }

  /** The kernel, size and shell dependencies each feed a different row reading or catalog. */
  @Test
  fun anotherSpaceReadingOrInstallDependencyIsAnotherSetup() {
    assertNotEquals(setup, setup.copy(stoppedKernelSpecs = FakeKernelSpecs()))
    assertNotEquals(setup, setup.copy(spaceSizes = FakeSpaceSizes(emptyMap())))
    assertNotEquals(setup, setup.copy(spaceShell = FakeSpaceShell()))
    assertNotEquals(setup, setup.copy(installScripts = FakeInstallScripts()))
    assertNotEquals(setup, setup.copy(languageServer = FakeLanguageServerPort()))
  }

  /** The Spaces view model lists from the repository the setup already holds. */
  @Test
  fun itsSpacesViewModelIsBuiltFromTheSetupPorts() = runTest {
    val model = setup.spacesViewModel()
    val state = model.uiState
    val panel = state.value
    val spaces = panel.spaces

    assertEquals(listOf(BASE_SPACE.id), spaces.map { it.id })
  }

  /** The two catalog view models read their own catalog from the same shell and scripts ports. */
  @Test
  fun itsCatalogViewModelsOfferTheirOwnCatalogs() {
    val harnessModel = setup.harnessesViewModel()
    val shellModel = setup.shellsViewModel()
    val harnessState = harnessModel.uiState
    val shellState = shellModel.uiState
    val harnessPanel = harnessState.value
    val shellPanel = shellState.value
    val harnessRows = harnessPanel.rows
    val shellRows = shellPanel.rows
    val harnessIds = harnessRows.map { row ->
      val entry = row.entry
      entry.id
    }
    val shellIds = shellRows.map { row ->
      val entry = row.entry
      entry.id
    }

    assertEquals(CHAT_HARNESS_CATALOG.map { it.id }, harnessIds)
    assertEquals(TERMINAL_SHELL_CATALOG.map { it.id }, shellIds)
  }

  /** The tools view model reads its own catalog from the same shell and scripts ports. */
  @Test
  fun itsToolsViewModelOffersTheTerminalToolCatalog() {
    val model = setup.toolsViewModel()
    val state = model.uiState
    val panel = state.value
    val rows = panel.rows
    val ids = rows.map { row ->
      val entry = row.entry
      entry.id
    }

    assertEquals(TERMINAL_TOOL_CATALOG.map { it.id }, ids)
  }

  /** A newly opened dialog has nothing pending to restore until its record is read. */
  @Test
  fun itsPendingRestoreViewModelStartsEmpty() {
    val model = setup.pendingRestoreViewModel()
    val state = model.uiState

    assertEquals(PendingRestoreState(), state.value)
  }

  private val setup = SpacesHomeScreenSetup(
    spaceRepository = FakeSpaceRepository(),
    spaceServers = FakeSpaceServers(),
    spaceEnvironments = FakeSpaceEnvironments(emptyMap()),
    stoppedKernelSpecs = FakeKernelSpecs(),
    spaceSizes = FakeSpaceSizes(emptyMap()),
    spaceShell = FakeSpaceShell(),
    installScripts = FakeInstallScripts(),
    languageServer = FakeLanguageServerPort(),
  )
}
