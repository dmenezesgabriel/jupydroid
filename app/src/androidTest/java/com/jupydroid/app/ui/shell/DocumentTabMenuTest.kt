package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.Editor
import com.jupydroid.app.FileEditor
import com.jupydroid.app.Terminal
import com.jupydroid.extension.api.RENAME_FIELD_TAG
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A document tab's long-press menu: Rename and Save As, the dialog they open, and the
 * two refusals the workspace can answer with.
 */
@RunWith(AndroidJUnit4::class)
class DocumentTabMenuTest : MainAreaTabStripFixture() {
  /**
   * A long press is a touch screen's right-click, so it opens the tab's context menu: Rename, the
   * `document-title`-bound `docmanager:rename` (`docmanager-extension/schema/plugin.json:75`), and
   * Save As, which VS Code's tab menu carries beside it.
   */
  @Test
  fun aLongPressOnADocumentTabOffersRenameAndSaveAs() {
    open.opened(FakeTabDocument("dir/a.ipynb"))
    strip(Editor("dir/a.ipynb"), FileEditor("b.py"))

    compose.tabInReach("a.ipynb").performTouchInput { longClick() }

    compose.onNodeWithText("Rename…").assertIsDisplayed()
    compose.onNodeWithText("Save As…").assertIsDisplayed()
  }

  /** Rename on the menu opens the same RenameFileDialog the row and the browser share. */
  @Test
  fun renameOnTheTabMenuOpensTheRenameDialog() {
    strip(Editor("dir/a.ipynb"), FileEditor("b.py"))

    compose.tabInReach("a.ipynb").performTouchInput { longClick() }
    compose.onNodeWithText("Rename…").performClick()

    compose.onNodeWithText("Rename file").assertIsDisplayed()
    compose.onNodeWithTag(RENAME_FIELD_TAG).assertIsDisplayed()
  }

  /** A tab without a path has nothing to rename or save - its menu holds no document row. */
  @Test
  fun aLongPressOnATerminalTabOffersNoDocumentRow() {
    strip(Terminal("1"), Editor("a.ipynb"))

    tab("Terminal 1").performTouchInput { longClick() }

    compose.onAllNodesWithText("Rename…").assertCountEquals(0)
  }

  /** The ask goes to the workspace - `context.rename` is a contents call in the reference too. */
  @Test
  fun confirmingTheRenameAsksTheWorkspaceToMoveTheDocument() {
    open.opened(FakeTabDocument("dir/a.ipynb"))
    strip(Editor("dir/a.ipynb"), FileEditor("b.py"))

    renameTab("a.ipynb", to = "renamed.ipynb")

    compose.waitUntil(5_000) { workspace.renames.isNotEmpty() }
    assertEquals(listOf("dir/a.ipynb" to "renamed.ipynb"), workspace.renames)
  }

  /**
   * `renameFile`'s 409 becomes `shouldOverwrite` and then `overwrite`
   * (`packages/docmanager/src/dialogs.ts`) - the same two-step the explorer's row rename runs.
   */
  @Test
  fun aTakenNameAsksToOverwrite() {
    workspace.nameIsTaken = true
    strip(Editor("a.ipynb"))

    renameTab("a.ipynb", to = "taken.ipynb")

    compose.onNodeWithText("Overwrite file?").assertIsDisplayed()
    compose.onNodeWithText("Overwrite").performClick()

    compose.waitUntil(5_000) { workspace.overwrites.isNotEmpty() }
    assertEquals(listOf("a.ipynb" to "taken.ipynb"), workspace.overwrites)
  }

  /**
   * A refusal that is not a taken name says why - the browser's `_doRename` answers every one but
   * the user's own cancel with `showErrorMessage('Rename Error', error)`
   * (`packages/filebrowser/src/listing.ts`), where a closed dialog alone would leave the user
   * guessing.
   */
  @Test
  fun aRenameTheDiskRefusesSaysWhy() {
    workspace.renameRefusal = IllegalArgumentException("nothing at 'a.ipynb' in the workspace to rename")
    strip(Editor("a.ipynb"))

    renameTab("a.ipynb", to = "b.ipynb")

    compose.waitUntil(5_000) { compose.onAllNodesWithText("Rename Error").fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("nothing at 'a.ipynb' in the workspace to rename").assertIsDisplayed()
    compose.onNodeWithText("OK").performClick()
    compose.onAllNodesWithText("Rename Error").assertCountEquals(0)
  }

  /** The overwrite after a taken name is refused the same way, and says so the same way. */
  @Test
  fun anOverwriteTheDiskRefusesSaysWhy() {
    workspace.nameIsTaken = true
    workspace.overwriteRefusal = IllegalStateException("could not replace 'full' in the workspace")
    strip(Editor("a.ipynb"))

    renameTab("a.ipynb", to = "full")
    compose.onNodeWithText("Overwrite").performClick()

    compose.waitUntil(5_000) { compose.onAllNodesWithText("Rename Error").fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("could not replace 'full' in the workspace").assertIsDisplayed()
  }
}
