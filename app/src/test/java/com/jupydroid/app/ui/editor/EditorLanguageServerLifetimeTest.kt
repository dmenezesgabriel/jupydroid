@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.LanguageServerClients
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * One `pylsp` serves every notebook on a Space, so the server may end only when the last notebook
 * closes - a second open notebook keeps it, exactly as a covered tab keeps its shell (ADR-0198).
 */
class EditorLanguageServerLifetimeTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun closingTheOnlyNotebook_endsTheSpacesLanguageServer() = runTest {
    val languageServer = FakeLanguageServerPort()
    val editor =
      loadedEditor(EditorSetup(languageServer = languageServer, languageServerClients = LanguageServerClients()))

    editor.onCleared()
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
  }

  @Test
  fun closingOneOfTwoNotebooks_keepsTheSharedServer() = runTest {
    val languageServer = FakeLanguageServerPort()
    val clients = LanguageServerClients()
    val first =
      loadedEditor(EditorSetup(notebookId = "nb-1", languageServer = languageServer, languageServerClients = clients))
    val second =
      loadedEditor(EditorSetup(notebookId = "nb-2", languageServer = languageServer, languageServerClients = clients))

    first.onCleared()
    advanceUntilIdle()
    val stoppedWhileOneIsOpen = languageServer.stoppedSpaces
    assertTrue("the open notebook still holds the shared server", stoppedWhileOneIsOpen.isEmpty())

    second.onCleared()
    advanceUntilIdle()
    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
  }

  /**
   * A run in flight when the last notebook closes is handed to the executions registry, and its
   * checkpoint still writes - but the document sync is the *screen's* work, and the screen is
   * gone. Keeping the watch alive on the kernel's scope let the checkpoint's cell update reach
   * `changeDocument`, whose lazy `serverFor` starts a fresh `pylsp` after the close that was
   * supposed to end the Space's only one; nothing then stopped it when the run drained.
   *
   * The sync that already happened when the kernel connected is the baseline: what this asserts
   * is that the detached run adds none, before the drain and after it.
   */
  @Test
  fun aRunOutlivingTheLastCloseDoesNotSyncTheDocumentAgain() = runTest {
    val languageServer = FakeLanguageServerPort()
    val repository = SlowToSaveNotebookRepository()
    val gateway = RecordingKernelGateway(raiseOn = "c1", runsUntilInterrupted = true)
    val editor = loadedEditor(EditorSetup(gateway = gateway, repository = repository, languageServer = languageServer))
    editor.runTheOnlyCell()
    advanceUntilIdle()
    repository.holdSaves()
    editor.onCleared()
    advanceUntilIdle()
    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
    val syncedAtClose = languageServer.syncCount()
    gateway.endHeldRuns()
    advanceUntilIdle()
    assertTrue("the run's checkpoint is what the drain waits on", repository.writeIsHeld)
    assertEquals("a closed screen's run does not feed the server", syncedAtClose, languageServer.syncCount())
    repository.releaseNewest()
    advanceUntilIdle()
    assertEquals("nor does the write that lands after it", syncedAtClose, languageServer.syncCount())
  }
}

/** How many `didChange` syncs the fake recorded - the document reaches the server only through one. */
private fun FakeLanguageServerPort.syncCount() = changes.size

/** Runs the one seeded code cell, a step at a time so no line here chains two calls. */
private fun EditorViewModel.runTheOnlyCell() {
  val notebookKernel = kernel
  notebookKernel.runCell(codeCell)
}
