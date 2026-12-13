package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A terminal's place in the main area: a second terminal stacks on the one open rather than
 * replacing it, and a terminal over an editor pushes like any other document does.
 * `NotebookBackStackTest` states the rule itself.
 */
class TerminalBackStackTest {
  /** A terminal opens the same way: a document of its own kind, pushed onto the browser. */
  @Test
  fun openingATerminalPushesItsScreen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))

    backStack.openTerminal("1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Terminal("1")), backStack)
  }

  /**
   * A second "new terminal" tap always opens a fresh session - two terminals never compare equal
   * by name, since the server mints a new one every time - so it stacks, the way the reference's
   * `terminal:create-new` adds a second tab rather than revealing the first.
   */
  @Test
  fun openingASecondTerminalStacksOnTheOneOpen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Terminal("1"))

    backStack.openTerminal("2")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Terminal("1"), Terminal("2")), backStack)
  }

  /** A terminal stacks on a document exactly as the other two kinds stack on each other. */
  @Test
  fun openingATerminalStacksOnAnEditorAndViceVersa() {
    val fromEditor = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Editor("nb-1"))
    fromEditor.openTerminal("1")
    assertEquals(listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Editor("nb-1"), Terminal("1")), fromEditor)

    val fromTerminal = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Terminal("1"))
    fromTerminal.openNotebook("nb-1")
    assertEquals(listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Terminal("1"), Editor("nb-1")), fromTerminal)
  }
}
