package com.jupydroid.app.ui.shell

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.Console
import com.jupydroid.app.Editor
import com.jupydroid.app.Explorer
import com.jupydroid.app.FileEditor
import com.jupydroid.app.Launcher
import com.jupydroid.app.Settings
import com.jupydroid.app.Terminal
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The strip as a tab list: every main-area entry gets a tab and the browser does not,
 * and a tab's press, close and order are the strip's own.
 */
@RunWith(AndroidJUnit4::class)
class MainAreaTabsTest : MainAreaTabStripFixture() {
  @Test
  fun everyMainAreaEntryGetsATabAndTheBrowserDoesNot() {
    strip(Editor("a.ipynb"), FileEditor("b.py"), Terminal("1"))

    tab("a.ipynb").assertIsDisplayed()
    tab("b.py").assertIsDisplayed()
    tab("Terminal 1").assertIsDisplayed()
    compose.onAllNodes(hasContentDescription("Tab: Files"), useUnmergedTree = true)
      .fetchSemanticsNodes().let { assertTrue("the list pane is not a tab", it.isEmpty()) }
  }

  /** A tab's press is `activateById` - the entry moves to the top and its document shows. */
  @Test
  fun tappingATabRevealsItsDocument() {
    strip(Editor("a.ipynb"), FileEditor("b.py"))

    compose.tabInReach("a.ipynb").performClick()

    assertEquals(Editor("a.ipynb"), backStack.last())
  }

  /** `application:close` - a clean document's tab leaves and the others stay. */
  @Test
  fun closingATabLeavesTheOthersOpen() {
    strip(Editor("a.ipynb"), FileEditor("b.py"), Terminal("1"))

    closeTab("b.py").performClick()

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("a.ipynb"), Terminal("1")), backStack)
    tab("b.py").assertIsNotDisplayed()
    tab("Terminal 1").assertIsDisplayed()
  }

  /**
   * `main.title.closable = widgets('main').length > 1` (`launcher-extension/src/index.ts:126`): a
   * launcher alone in the main area draws no close affordance, and beside another tab it does.
   */
  @Test
  fun aLoneLauncherTabDrawsNoCloseAndASecondTabGivesItOne() {
    strip(Launcher)
    compose.onAllNodes(hasContentDescription("Close tab: Launcher"), useUnmergedTree = true)
      .fetchSemanticsNodes().let { assertTrue(it.isEmpty()) }

    // The count is read live: a second main-area widget arriving gives the launcher's its close.
    backStack.add(backStack.size - 1, Editor("a.ipynb"))
    compose.waitForIdle()

    closeTab("Launcher").assertIsDisplayed()
  }

  /** Settings and Console are tabs like the documents - the plan's own list. */
  @Test
  fun settingsAndConsoleAreTabsToo() {
    strip(Editor("a.ipynb"), Settings, Console("p", "Console 1"))

    tab("Settings").assertIsDisplayed()
    tab("Console 1").assertIsDisplayed()
  }

  /**
   * `activateById` changes the current widget and **never the tab's place** - this is the
   * regression the whole fix is for: the stack promotes the pressed entry (the scene draws its
   * top), but the strip reads `orderedAsOpened` and the row does not move.
   */
  @Test
  fun clickingATabActivatesItWithoutMovingIt() {
    strip(Editor("a.ipynb"), FileEditor("b.py"), Terminal("1"))

    fun tabsLeftToRight(): List<String> = compose.onAllNodes(hasContentDescription("Tab: ", substring = true))
      .fetchSemanticsNodes()
      .sortedBy { it.boundsInRoot.left }
      .map { it.config[SemanticsProperties.ContentDescription].joinToString() }

    assertEquals(listOf("Tab: a.ipynb", "Tab: b.py", "Tab: Terminal 1"), tabsLeftToRight())

    compose.tabInReach("a.ipynb").performClick()

    assertEquals(Editor("a.ipynb"), backStack.last())
    assertEquals(listOf("Tab: a.ipynb", "Tab: b.py", "Tab: Terminal 1"), tabsLeftToRight())
  }
}
