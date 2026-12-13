package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The launcher's place in the main area: a document opened from its list leaves it open beneath,
 * and it is closable only while another main widget is there to close it to.
 * `NotebookBackStackTest` states the rule itself.
 */
class LauncherBackStackTest {
  /** The Launcher is a detail-pane destination: it pushes onto the bare browser. */
  @Test
  fun openingTheLauncherPushesIt() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))

    backStack.openLauncher()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Launcher), backStack)
  }

  @Test
  fun openingTheLauncherAlreadyOnTopChangesNothing() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Launcher)

    backStack.openLauncher()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Launcher), backStack)
  }

  /**
   * Reaching the launcher stacks it on top of an open document rather than replacing it -
   * `openSettings`'s own shape, since visiting it must not dispose the document underneath. The
   * reference adds it as a main-area *tab* beside the open ones (`launcher:create`).
   */
  @Test
  fun openingTheLauncherStacksOnTopOfAnOpenDocument() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"))

    backStack.openLauncher()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Launcher), backStack)
  }

  /**
   * At most one Launcher ever exists (the reference's own rule, `maybeCreate`'s). A `data object`
   * key shares `contentKey` across equal entries, so a second `Launcher` beneath anything stacked
   * over it - `[Explorer, Launcher, Settings]` - must come forward rather than be duplicated, the
   * same invariant documents have.
   */
  @Test
  fun openingTheLauncherWithOneDeeperInTheStackPromotesIt() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Launcher, Settings)

    backStack.openLauncher()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Settings, Launcher), backStack)
  }

  /**
   * The Launcher is a tab like any other main-area widget: opening a document **from the browser**
   * does not close it - `launcher.dispose()` runs only when the launcher itself spawned the
   * widget (`add(item, 'main', {ref: id})`, `launcher-extension/src/index.ts:95-106`), which is
   * the launch handler's rule, not the opener's.
   */
  @Test
  fun openingANotebookFromTheListLeavesTheLauncherOpen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Launcher)

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Launcher, Editor("nb-1")), backStack)
  }

  /** The launcher stays open even with documents stacked between. */
  @Test
  fun openingAFileLeavesALauncherStackedOverTheOpenDocument() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Launcher)

    backStack.openFile("a.py")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Launcher, FileEditor("a.py")), backStack)
  }

  /**
   * `shell.isEmpty('main')` - the question `maybeCreate` asks. A lone browser is an empty main
   * area; a Launcher, a document, or anything stacked in the detail slot is not.
   */
  @Test
  fun theMainAreaIsEmptyOnlyWhenNoDetailEntryExists() {
    assertEquals(true, listOf<NavKey>(Explorer(BASE_SPACE.id)).mainAreaIsEmpty())
    assertEquals(false, listOf<NavKey>(Explorer(BASE_SPACE.id), Launcher).mainAreaIsEmpty())
    assertEquals(false, listOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1")).mainAreaIsEmpty())
    assertEquals(false, listOf<NavKey>(Explorer(BASE_SPACE.id), Launcher, Settings).mainAreaIsEmpty())
  }

  /**
   * `main.title.closable = Array.from(labShell.widgets('main')).length > 1`
   * (`launcher-extension/src/index.ts:126`) - a launcher that is the *only* thing in the main area
   * gets no close affordance, because there is nothing beneath it to return to. The count is of
   * main widgets, so a document or the Settings underneath it is what makes it closable.
   */
  @Test
  fun aLauncherIsClosableOnlyWhileAnotherMainWidgetExists() {
    assertEquals(false, listOf<NavKey>(Explorer(BASE_SPACE.id)).launcherIsClosable())
    assertEquals(false, listOf<NavKey>(Explorer(BASE_SPACE.id), Launcher).launcherIsClosable())
    assertEquals(true, listOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Launcher).launcherIsClosable())
    assertEquals(true, listOf<NavKey>(Explorer(BASE_SPACE.id), Launcher, Settings).launcherIsClosable())
  }
}
