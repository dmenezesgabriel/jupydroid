package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Settings' place in the main area: opening it twice over a document promotes the one Settings
 * rather than pushing a second, and a notebook opened while it is up leaves it where it is.
 * `NotebookBackStackTest` states the rule itself.
 */
class SettingsBackStackTest {
  /** Settings, opened with nothing else showing, pushes onto the bare browser. */
  @Test
  fun openingSettingsPushesItsScreen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))

    backStack.openSettings()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Settings), backStack)
  }

  @Test
  fun openingSettingsAlreadyOnTopChangesNothing() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Settings)

    backStack.openSettings()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Settings), backStack)
  }

  /**
   * A Settings left **beneath** something stacked over it is promoted, not duplicated: the key is a
   * `data object`, so two equal entries share one `contentKey` - one `ViewModelStore` and one
   * `SaveableStateHolder` slot - and popping either would clear state the other still needs.
   *
   * This is [openLauncher]'s invariant, and it was missing here while only the top was checked: a
   * terminal or a document opened over Settings made the next Settings tap a second entry.
   */
  @Test
  fun openingSettingsStackedBeneathSomethingElsePromotesItInstead() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Settings, Editor("nb-1"))

    backStack.openSettings()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Settings), backStack)
  }

  /**
   * Settings stacks on top of an open notebook rather than replacing it - [openConsole]'s own
   * reason: visiting it should not dispose the document underneath, so Back has to return there.
   */
  @Test
  fun openingSettingsStacksOnTopOfAnOpenNotebook() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"))

    backStack.openSettings()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Settings), backStack)
  }

  /**
   * A document opened while Settings shows leaves both beneath - Settings is a main-area widget
   * too, and the document it sat on is still an open tab.
   */
  @Test
  fun openingANotebookWhileSettingsIsOpenLeavesBothBeneath() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Settings)

    backStack.openNotebook("nb-2")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Settings, Editor("nb-2")), backStack)
  }
}
