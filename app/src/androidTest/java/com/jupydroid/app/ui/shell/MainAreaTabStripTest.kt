package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.Console
import com.jupydroid.app.Editor
import com.jupydroid.app.Explorer
import com.jupydroid.app.Launcher
import com.jupydroid.app.SpacesHome
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The tab strip at one pane: the destination-named arrow that leads it, what it names, and what a
 * press on it closes.
 *
 * The arrow is the strip's own anatomy rather than a bar's: JupyterLab's tabbed mode and VS Code
 * both leave the document area through it, so a bare `EditorScreen` has nothing to go back with.
 * The strip's tab list is `MainAreaTabsTest`'s, its close gate `DirtyTabCloseTest`'s and its
 * long-press menu `DocumentTabMenuTest`'s; the wiring half, that every detail entry draws a tab,
 * is `MultiDocumentNavigationTest`'s.
 */
@RunWith(AndroidJUnit4::class)
class MainAreaTabStripTest : MainAreaTabStripFixture() {
  /**
   * At one pane the strip leads with the Up affordance - the navigation icon Material gives a
   * detail pane's top bar, and the tab row is where IntelliJ's own Back/Forward live
   * (`EditorTabbedContainer`). The label names the **destination**: over the browser it is
   * "Back to files", not the system bar's bare "Back" an earlier flow sweep collided with.
   */
  @Test
  fun atOnePaneTheStripLeadsWithAnArrowThatNamesTheBrowser() {
    strip(Editor("a.ipynb"), twoPane = false)

    compose.onNodeWithContentDescription("Back to files").assertIsDisplayed()
  }

  /**
   * The Spaces home is beneath a document only for the frames a popped entry still draws while it
   * leaves - and it is named like any other destination rather than refused as a non-tab.
   */
  @Test
  fun atOnePaneTheArrowOverTheHomeNamesTheSpaces() {
    strip(Editor("a.ipynb"), twoPane = false, root = SpacesHome)

    compose.onNodeWithContentDescription("Back to Spaces").assertIsDisplayed()
  }

  /** Beside a browser there is nothing to go back to - closing is the tab's ✕, so no arrow. */
  @Test
  fun atTwoPanesTheStripDrawsNoArrow() {
    strip(Editor("a.ipynb"), twoPane = true)

    compose.onAllNodes(hasContentDescription("Back", substring = true)).assertCountEquals(0)
  }

  /**
   * The arrow leaves the way the old pane dismiss did: the top entry is removed and whatever was
   * beneath it shows - `closeMainAreaTab`, the very path the ✕ takes, because an arrow and a cross
   * emptying the same area are the one act the reference calls `application:close`.
   */
  @Test
  fun theArrowClosesTheTopDocumentAndRevealsWhatWasUnderIt() {
    strip(Editor("a.ipynb"), twoPane = false)

    compose.onNodeWithContentDescription("Back to files").performClick()

    assertEquals(listOf(Explorer(BASE_SPACE.id)), backStack)
  }

  /**
   * The destination names what is *actually* beneath: a Console over its notebook goes "Back to"
   * that document, not to a canned label - the old per-screen strings were written by callers that
   * could only guess what was under them.
   */
  @Test
  fun overAnotherDocumentTheArrowNamesThatDocument() {
    strip(Editor("a.ipynb"), Console("a.ipynb"), twoPane = false)

    compose.onNodeWithContentDescription("Back to a.ipynb").assertIsDisplayed()
  }

  /** A dirty document asks before the arrow takes it away - the same `saveBeforeClose` the ✕ runs. */
  @Test
  fun theArrowOnADirtyDocumentAsksFirst() {
    open.opened(FakeTabDocument("a.ipynb", isDirty = true))
    strip(Editor("a.ipynb"), twoPane = false)

    compose.onNodeWithContentDescription("Back to files").performClick()

    compose.onNodeWithText("Save your work").assertIsDisplayed()
    assertTrue("the ask, not the pop", backStack.contains(Editor("a.ipynb")))
  }

  /**
   * `main.title.closable` rules the ✕, not the arrow: a lone launcher at one pane still gets the
   * way back, because there *is* something beneath it here - the browser.
   */
  @Test
  fun aLoneLauncherAtOnePaneStillDrawsTheArrow() {
    strip(Launcher, twoPane = false)

    compose.onNodeWithContentDescription("Back to files").assertIsDisplayed()

    compose.onNodeWithContentDescription("Back to files").performClick()

    assertEquals(listOf(Explorer(BASE_SPACE.id)), backStack)
  }
}
