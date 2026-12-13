@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.domain.model.BASE_SPACE
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Run, stop and delete as the panel sees them: the row a run or a stop marks, the rows
 * following a server that starts and stops without the panel, the language server a stop
 * ends, and the delete that waits on its own stop.
 *
 * Split out of `SpacesViewModelTest` once that file crossed the 500-line gate.
 */
class SpacesViewModelRunStopTest : SpacesViewModelFixture() {
  @Test
  fun runMarksTheSpaceRunning() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)

    model.run(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(setOf(BASE_SPACE.id), model.uiState.value.running)
  }

  @Test
  fun stopMarksTheSpaceStopped() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    model.run(BASE_SPACE.id)
    advanceUntilIdle()

    model.stop(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(emptySet<String>(), model.uiState.value.running)
  }

  /**
   * Stop is the Space's own control, and the Space started its language server: stopping the
   * server alone left `pylsp` running past the grace (GAP-226). The language server's half is
   * what this asserts, per Space.
   */
  @Test
  fun stopEndsTheSpacesLanguageServerToo() = runTest {
    val languageServer = FakeLanguageServerPort()
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes, languageServer)
    model.run(BASE_SPACE.id)
    advanceUntilIdle()

    model.stop(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
  }

  /**
   * The rows follow the port's processes, not the panel's own calls: a cell's lazy start and an
   * idle server's self-stop both reach the home without a tap on it.
   */
  @Test
  fun theRowsFollowAServerThatStartsAndStopsWithoutThePanel() = runTest {
    val model = SpacesViewModel(repository, servers, environments, kernelSpecs, sizes)
    advanceUntilIdle()

    servers.run(BASE_SPACE.id)
    advanceUntilIdle()
    assertEquals(setOf(BASE_SPACE.id), model.uiState.value.running)

    servers.stop(BASE_SPACE.id)
    advanceUntilIdle()
    assertEquals(emptySet<String>(), model.uiState.value.running)
  }

  /** A Space's files are never deleted from under its own live server. */
  @Test
  fun deleteStopsARunningSpaceBeforeRemovingIt() = runTest {
    val witness = DeleteWitnessSpaceRepository(repository, servers)
    val model = SpacesViewModel(witness, servers, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()
    model.run("space-1")
    advanceUntilIdle()

    model.delete("space-1")
    advanceUntilIdle()

    assertEquals(emptySet<String>(), witness.runningAtDelete)
    assertEquals(listOf(BASE_SPACE.id), ids(model))
  }

  /**
   * The language server's process is one of the Space's, so Delete ends it before the tree it is
   * standing in is removed - the same shape `DeleteWitnessSpaceRepository` holds for the server.
   */
  @Test
  fun deleteEndsTheSpacesLanguageServerBeforeRemovingIt() = runTest {
    val languageServer = FakeLanguageServerPort()
    val witness = DeleteWitnessSpaceRepository(repository, servers, languageServer)
    val model = SpacesViewModel(witness, servers, environments, kernelSpecs, sizes, languageServer)
    model.create("Thesis")
    advanceUntilIdle()
    model.run("space-1")
    advanceUntilIdle()

    model.delete("space-1")
    advanceUntilIdle()

    assertEquals(listOf("space-1"), witness.languageServerStoppedAtDelete)
    assertEquals(listOf(BASE_SPACE.id), ids(model))
  }

  /** A server that outlives its Stop keeps its Space: the delete is refused and says which. */
  @Test
  fun aDeleteIsRefusedWhileTheServerOutlivesItsStop() = runTest {
    val outliving = OutlivingSpaceServers(servers)
    val model = SpacesViewModel(repository, outliving, environments, kernelSpecs, sizes)
    model.create("Thesis")
    advanceUntilIdle()
    model.run("space-1")
    advanceUntilIdle()

    model.delete("space-1")
    advanceUntilIdle()

    assertTrue(model.uiState.value.failure!!.contains("space-1"))
    assertEquals(listOf(BASE_SPACE.id, "space-1"), ids(model))
  }
}
