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
    val editor = loadedEditor(languageServer = languageServer, languageServerClients = LanguageServerClients())

    editor.onCleared()
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
  }

  @Test
  fun closingOneOfTwoNotebooks_keepsTheSharedServer() = runTest {
    val languageServer = FakeLanguageServerPort()
    val clients = LanguageServerClients()
    val first = loadedEditor(notebookId = "nb-1", languageServer = languageServer, languageServerClients = clients)
    val second = loadedEditor(notebookId = "nb-2", languageServer = languageServer, languageServerClients = clients)

    first.onCleared()
    advanceUntilIdle()
    val stoppedWhileOneIsOpen = languageServer.stoppedSpaces
    assertTrue("the open notebook still holds the shared server", stoppedWhileOneIsOpen.isEmpty())

    second.onCleared()
    advanceUntilIdle()
    assertEquals(listOf(BASE_SPACE.id), languageServer.stoppedSpaces)
  }
}
