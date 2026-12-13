package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A console's place in the main area: it opens on top of the document already there, and a
 * standalone console sweeps an attached one instead of the two sharing the stack.
 * `NotebookBackStackTest` states the reveal-don't-reopen rule.
 */
class ConsoleBackStackTest {
  /**
   * A Console stacks on top of the notebook it shares a kernel with, and that is its reason to
   * exist: Back has to return to the still-open notebook, not to the browser. [openConsole] is
   * not [openNotebook]'s twin for that reason.
   */
  @Test
  fun openingAConsolePushesItOnTopOfTheOpenNotebook() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"))

    backStack.openConsole("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1")), backStack)
  }

  @Test
  fun openingTheConsoleAlreadyOnTopChangesNothing() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1"))

    backStack.openConsole("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1")), backStack)
  }

  /**
   * A document opened while a Console shows leaves the console's whole stack beneath it: the
   * console is a main-area widget like any other now, and so is the notebook it was attached to.
   */
  @Test
  fun openingADifferentNotebookWhileAConsoleIsOpenLeavesEverythingBeneath() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1"))

    backStack.openNotebook("nb-2")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1"), Editor("nb-2")), backStack)
  }

  /**
   * Reopening the notebook a Console is stacked over promotes the notebook **past** the console -
   * reveal moves it to the top, and the console stays open beneath, the way the reference keeps
   * an attached console's tab when its notebook's is activated.
   */
  @Test
  fun reopeningTheNotebookUnderAnOpenConsolePromotesItPastTheConsole() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1"))

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Console("nb-1"), Editor("nb-1")), backStack)
  }

  /**
   * A Launcher-made Console is a document in its own right - `shell.add(panel, 'main')`
   * (`console-extension/src/index.ts`), not [openConsole]'s stack-on-top - and the launcher that
   * minted it is disposed by the launch handler, not by this opener.
   */
  @Test
  fun aStandaloneConsoleStacksOnTheDetail() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Launcher)

    backStack.openStandaloneConsole("console-1-x", "Console 1")

    assertEquals(
      listOf(Explorer(BASE_SPACE.id), Launcher, Console("console-1-x", "Console 1")),
      backStack,
    )
  }

  /**
   * One console at a time. `entry<Console>` reads the *single* `consoleSession` holder, so a
   * second Console entry anywhere in the stack would draw its screen against the newer kernel -
   * the sweep is in both openers for that reason, not only the standalone's.
   */
  @Test
  fun aStandaloneConsoleSweepsAnAttachedOne() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1"))

    backStack.openStandaloneConsole("console-1-x", "Console 1")

    assertEquals(
      listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("console-1-x", "Console 1")),
      backStack,
    )
  }

  @Test
  fun aSecondStandaloneConsoleReplacesTheFirst() {
    val backStack =
      mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Console("console-1-x", "Console 1"))

    backStack.openStandaloneConsole("console-2-y", "Console 2")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Console("console-2-y", "Console 2")), backStack)
  }

  @Test
  fun openingAnAttachedConsoleSweepsAStandaloneOneFromTheStack() {
    val backStack = mutableListOf<NavKey>(
      Explorer(BASE_SPACE.id),
      Editor("nb-1"),
      Console("console-1-x", "Console 1"),
    )

    backStack.openConsole("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Console("nb-1")), backStack)
  }
}
