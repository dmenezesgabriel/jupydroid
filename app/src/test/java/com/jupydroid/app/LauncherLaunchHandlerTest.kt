package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.ui.launcher.LaunchedDocument
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [LaunchedDocument.openIn] - what `rememberLaunchHandler` does with the card a launch answered.
 * The composable's own reach is `LauncherNavigationTest`'s; this pins the mapping itself: a card
 * naming a path goes through the shell's own opener (`docmanager:open` decides the kind from the
 * path), and a shell card pushes its terminal.
 */
class LauncherLaunchHandlerTest {
  @Test
  fun aCreatedNotebookHandsItsPathToTheOpener() {
    val opened = mutableListOf<String>()

    LaunchedDocument.CreatedNotebook("notes/a.ipynb").openIn(mutableListOf(), { opened += it }, {})

    assertEquals(listOf("notes/a.ipynb"), opened)
  }

  @Test
  fun aCreatedFileHandsItsPathToTheOpener() {
    val opened = mutableListOf<String>()

    LaunchedDocument.CreatedFile("notes/a.txt").openIn(mutableListOf(), { opened += it }, {})

    assertEquals(listOf("notes/a.txt"), opened)
  }

  @Test
  fun anOpenedTerminalPushesItsShell() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))

    LaunchedDocument.OpenedTerminal("1").openIn(backStack, {}, {})

    assertEquals(Terminal("1"), backStack.last())
  }
}
