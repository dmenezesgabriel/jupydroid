package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.Editor
import com.jupydroid.app.Explorer
import com.jupydroid.app.FileEditor
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The `jp-mod-dirty` dot and what a close does with it: the dot takes the ✕'s slot and
 * a close runs `saveBeforeClose` before the tab leaves.
 */
@RunWith(AndroidJUnit4::class)
class DirtyTabCloseTest : MainAreaTabStripFixture() {
  /**
   * `jp-mod-dirty`: a document owing a write carries the dot in its close slot - the reference
   * swaps the close icon for the busy marker and keeps it the close button
   * (`icons.css:268-278`), which is also what a tab needs on a screen with no hover.
   */
  @Test
  fun aDirtyDocumentsTabWearsTheDot() {
    strip(Editor("a.ipynb"), FileEditor("b.py"))
    open.opened(FakeTabDocument("a.ipynb", isDirty = true))

    tab("a.ipynb").assertIsDisplayed()
    compose.waitUntil(5_000) {
      compose.onAllNodes(hasContentDescription("Unsaved changes"), useUnmergedTree = true)
        .fetchSemanticsNodes().isNotEmpty()
    }
  }

  /**
   * `saveBeforeClose` word for word (`dialogs.ts:155-180`): a dirty tab's close asks, Cancel keeps
   * the tab, Discard drops the work and the tab.
   */
  @Test
  fun closingADirtyTabAsksAndDiscardClosesIt() {
    val document = FakeTabDocument("a.ipynb", isDirty = true)
    open.opened(document)
    strip(Editor("a.ipynb"), FileEditor("b.py"))

    closeTab("a.ipynb").performClick()
    compose.onNodeWithText("Save your work").assertIsDisplayed()
    compose.onNodeWithText("Cancel").performClick()

    assertTrue("Cancel leaves the tab", backStack.contains(Editor("a.ipynb")))
    assertEquals(0, document.discards)

    closeTab("a.ipynb").performClick()
    compose.onNodeWithText("Discard").performClick()

    assertEquals(1, document.discards)
    assertEquals(listOf(Explorer(BASE_SPACE.id), FileEditor("b.py")), backStack)
  }

  /** Save writes first and closes only when nothing is left owed - the flush's own continuation. */
  @Test
  fun closingADirtyTabOnSaveWritesThenCloses() {
    val document = FakeTabDocument("a.ipynb", isDirty = true)
    open.opened(document)
    strip(Editor("a.ipynb"))

    closeTab("a.ipynb").performClick()
    compose.onNodeWithText("Save").performClick()

    assertEquals(1, document.savesRequested)
    assertFalse(backStack.contains(Editor("a.ipynb")))
  }

  /**
   * A document that is **not** on top asks the same way - JupyterLab's close does not activate the
   * widget first (`widgetmanager.ts` closes where it stands), so the dialog appears over whatever
   * is current.
   */
  @Test
  fun aDirtyTabThatIsNotOnTopStillAsksBeforeClosing() {
    val document = FakeTabDocument("a.ipynb", isDirty = true)
    open.opened(document)
    strip(Editor("a.ipynb"), FileEditor("b.py"))

    closeTab("a.ipynb").performClick()

    compose.onNodeWithText("Save your work").assertIsDisplayed()
    assertEquals("the current tab never moved", FileEditor("b.py"), backStack.last())
  }
}
