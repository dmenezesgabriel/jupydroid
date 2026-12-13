@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.SpaceSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Settings reached from a row: the Space's own environments and kernel choices read when
 * the panel opens, an environment registered and the list re-read while it stays shown, a
 * refusal in the port's words, and the settings a configured row carries.
 *
 * Split out of `SpacesViewModelTest` once that file crossed the 500-line gate.
 */
class SpacesViewModelSettingsTest : SpacesViewModelFixture() {
  /** Settings reads a stopped Space's disk, so listing is not an act and never holds the panel. */
  @Test
  fun openSettingsShowsTheSpacesOwnWithoutHoldingThePanel() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(listOf(STATS), model.uiState.value.environments)
    assertFalse(model.uiState.value.busy)
  }

  /** A refused read says why, and leaves no list behind that belonged to another Space. */
  /** Settings shows what the disk now says, so a registered env reads as registered at once. */
  @Test
  fun registerEnvironmentRelistsTheSpacesEnvironmentsShowingItRegistered() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    model.registerEnvironment(BASE_SPACE.id, STATS.path)
    advanceUntilIdle()

    assertEquals(listOf(STATS.copy(registeredAs = "stats")), model.uiState.value.environments)
    assertFalse(model.uiState.value.busy)
  }

  /** The default kernel is picked among what the stopped Space's disk lists, so Settings reads them. */
  @Test
  fun openSettingsShowsTheSpacesKernelChoices() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)

    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(listOf(PYTHON3_SPEC, STATS_SPEC), model.uiState.value.kernelChoices)
  }

  /** A registration adds a spec, so the choices are read again and the new kernel can be the default. */
  @Test
  fun registerEnvironmentRereadsTheKernelChoices() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    model.registerEnvironment(BASE_SPACE.id, STATS.path)
    advanceUntilIdle()

    assertEquals(2, kernelSpecs.reads)
  }

  /**
   * The re-read after a Register keeps the lists on screen: dropping them collapsed the dialog's
   * scroll to the top, taking the row just registered out of view.
   */
  @Test
  fun registerEnvironmentKeepsTheListShownWhileItIsReread() = runTest {
    val gated = RereadGatedSpaceEnvironments(environments)
    val model = SpacesViewModel(repository, servers, gated, kernelSpecs, sizes)
    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    model.registerEnvironment(BASE_SPACE.id, STATS.path)
    advanceUntilIdle()

    assertEquals(listOf(STATS), model.uiState.value.environments)
    gated.release.complete(Unit)
    advanceUntilIdle()
    assertEquals(listOf(STATS.copy(registeredAs = "stats")), model.uiState.value.environments)
  }

  @Test
  fun aRefusedRegistrationIsReportedInThePortsWords() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)

    model.registerEnvironment(BASE_SPACE.id, "envs/nowhere")
    advanceUntilIdle()

    assertTrue(model.uiState.value.failure.orEmpty().contains("envs/nowhere"))
  }

  /** Settings shows the refusal of its own acts, so it opens on none left from an earlier one. */
  @Test
  fun openSettingsClearsAnEarlierRefusal() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.registerEnvironment(BASE_SPACE.id, "envs/nowhere")
    advanceUntilIdle()

    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    assertNull(model.uiState.value.failure)
  }

  @Test
  fun aRefusedEnvironmentListingIsReportedAndShowsNone() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.openSpaceSettings(BASE_SPACE.id)
    advanceUntilIdle()

    model.openSpaceSettings("space-404")
    advanceUntilIdle()

    assertNull(model.uiState.value.environments)
    assertTrue(model.uiState.value.failure.orEmpty().contains("space-404"))
  }

  @Test
  fun configureStoresTheSettingsAndTheRowCarriesThem() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()

    model.configure("space-1", SpaceSettings(idleShutdownMinutes = 2))
    advanceUntilIdle()

    assertEquals(2, model.uiState.value.spaces.last().settings.idleShutdownMinutes)
    assertEquals(2, repository.spaces().last().settings.idleShutdownMinutes)
  }

  /**
   * Nothing is applied to a running process, so a running Space's settings are refused rather
   * than saved for a start the person did not ask for. The message names the Space.
   */
  @Test
  fun configuringARunningSpaceIsRefusedAndWritesNothing() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()
    model.run("space-1")
    advanceUntilIdle()

    model.configure("space-1", SpaceSettings(idleShutdownMinutes = 2))
    advanceUntilIdle()

    assertTrue(model.uiState.value.failure.toString(), model.uiState.value.failure!!.contains("space-1"))
    assertEquals(SpaceSettings(), repository.spaces().last().settings)
  }

  /** The port's own refusal of an out-of-range value reaches the panel as the port worded it. */
  @Test
  fun anOutOfRangeIdleShutdownSurfacesThePortsMessage() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    model.configure(BASE_SPACE.id, SpaceSettings(idleShutdownMinutes = -1))
    advanceUntilIdle()

    assertTrue(model.uiState.value.failure.toString(), model.uiState.value.failure!!.contains("-1"))
  }
}
