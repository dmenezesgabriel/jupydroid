@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.BASE_SPACE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacesViewModelTest : SpacesViewModelFixture() {
  @Test
  fun aPanelListsBaseOnOpen() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), ids(model))
  }

  @Test
  fun createListsTheNewSpaceAfterBase() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)

    model.create("Thesis")
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, "space-1"), ids(model))
    assertEquals("Thesis", model.uiState.value.spaces.last().name)
  }

  /** The id is the directory and keeps it for life (ADR-0010); only the row's name moves. */
  @Test
  fun renameChangesTheNameAndKeepsTheId() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()

    model.rename("space-1", "Dissertation")
    advanceUntilIdle()

    assertEquals("space-1" to "Dissertation", model.uiState.value.spaces.last().let { it.id to it.name })
  }

  @Test
  fun deleteRemovesTheRow() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()

    model.delete("space-1")
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), ids(model))
  }

  @Test
  fun busyHoldsWhileAnActRunsAndClearsWhenItLands() = runTest {
    val gated = GatedSpaceRepository(repository)
    val model = SpacesViewModel(gated, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    model.create("Thesis")
    advanceUntilIdle()
    assertTrue(model.uiState.value.busy)

    gated.release.complete(Unit)
    advanceUntilIdle()
    assertFalse(model.uiState.value.busy)
  }

  /**
   * The port hands the create's copy fraction up; the panel shows it for the copy's whole length
   * and drops it with `busy` when the act lands.
   */
  @Test
  fun aCreateShowsItsCopyFractionWhileInFlight() = runTest {
    val reporting = ReportingSpaceRepository(repository)
    val model = SpacesViewModel(reporting, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    model.create("Thesis")
    advanceUntilIdle()
    assertEquals(0.5f, model.uiState.value.progress)
    assertTrue(model.uiState.value.busy)

    reporting.release.complete(Unit)
    advanceUntilIdle()
    assertNull(model.uiState.value.progress)
    assertEquals(listOf(BASE_SPACE.id, "space-1"), ids(model))
  }

  /** Two taps in one frame make one Space: an act does not start while another is in flight. */
  @Test
  fun anActIsRefusedWhileAnotherIsInFlight() = runTest {
    val gated = GatedSpaceRepository(repository)
    val model = SpacesViewModel(gated, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    model.create("Thesis")
    model.create("Thesis")
    gated.release.complete(Unit)
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, "space-1"), ids(model))
  }

  /** The screen declines to draw delete on base; the port still refuses it, and says why. */
  @Test
  fun aRefusedDeleteSurfacesThePortsMessage() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)

    model.delete(BASE_SPACE.id)
    advanceUntilIdle()

    assertTrue(model.uiState.value.failure!!.contains("cannot delete the bundled base Space"))
    assertEquals(listOf(BASE_SPACE.id), ids(model))
    assertFalse(model.uiState.value.busy)
  }

  /** A failed list keeps the rows it would have replaced, and says why it failed. */
  @Test
  fun aFailedListKeepsTheLastGoodRows() = runTest {
    val refusing = RefusingSpaceRepository(repository)
    val model = SpacesViewModel(refusing, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    refusing.refusingList = true
    model.create("Thesis")
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), ids(model))
    assertEquals(RefusingSpaceRepository.REFUSAL, model.uiState.value.failure)
  }

  @Test
  fun theNextActClearsThePreviousFailure() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.delete(BASE_SPACE.id)
    advanceUntilIdle()

    model.create("Thesis")
    advanceUntilIdle()

    assertNull(model.uiState.value.failure)
  }
}
