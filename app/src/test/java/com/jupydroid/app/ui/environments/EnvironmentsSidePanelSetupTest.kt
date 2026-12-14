@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.environments

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeSpaceEnvironmentCreation
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceKernelRegistration
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.PythonEnvironment
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * What one environments panel is built from is one value when the same panel is wired twice.
 *
 * [EnvironmentsSidePanel] was told seven things - five dependencies, its modifier and its view
 * model - and its dependencies travel as [EnvironmentsSidePanelSetup], which also hides which five
 * members build [EnvironmentsPanelViewModel] so the call site names each port once (ADR-0241).
 *
 * ```
 * EnvironmentsSidePanel(setup = EnvironmentsSidePanelSetup(spaceId = …, …))
 * ```
 */
class EnvironmentsSidePanelSetupTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun theSameDependenciesTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The Space the panel reads is fixed at construction, so another Space is another setup. */
  @Test
  fun anotherSpaceIsAnotherSetup() {
    assertNotEquals(setup(), setup(spaceId = "other-space"))
  }

  /** The view model is built from the five members the setup already holds, not named again at the call site. */
  @Test
  fun itsViewModelIsBuiltFromTheFivePortsThePanelDraws() = runTest {
    val viewModel = setup().environmentsPanelViewModel()

    viewModel.refresh()
    advanceUntilIdle()
    val state = viewModel.uiState
    val snapshot = state.value

    assertEquals(listOf(environment), snapshot.environments)
  }

  /** The five dependencies one environments panel hands its composable, rebuilt from the same references. */
  private fun setup(spaceId: String = BASE_SPACE.id) = EnvironmentsSidePanelSetup(
    spaceEnvironments = spaceEnvironments,
    spaceEnvironmentCreation = creation,
    spaceKernelRegistration = registration,
    workspaceRepository = workspace,
    spaceId = spaceId,
  )

  private val environment = PythonEnvironment("proj/.venv", hasIpykernel = true)
  private val spaceEnvironments = FakeSpaceEnvironments(seeded = mapOf(BASE_SPACE.id to listOf(environment)))
  private val creation = FakeSpaceEnvironmentCreation()
  private val registration = FakeSpaceKernelRegistration()
  private val workspace = FakeWorkspaceRepository()
}
