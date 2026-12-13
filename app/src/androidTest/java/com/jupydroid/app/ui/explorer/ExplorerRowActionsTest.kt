package com.jupydroid.app.ui.explorer

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.extension.api.RENAME_FIELD_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A row's own actions: a long press offers rename, and a rename or a delete asks
 * before it moves or removes anything.
 */
@RunWith(AndroidJUnit4::class)
class ExplorerRowActionsTest : ExplorerScreenFixture() {
  /**
   * A row's own actions, behind the gesture Android puts them behind.
   *
   * The reference opens these from a right-click context menu on the row
   * (`filebrowser-extension`'s `filebrowser:rename`); Winlator's browser puts the same two behind
   * a per-row menu as well (`ContainerFileManagerFragment.showListItemMenu`). Long press is the
   * touch equivalent, and it is what Home's notebook rows already use, so the app has one gesture
   * for "what else can I do to this row" rather than two.
   */
  @Test
  fun aLongPressOnARowOffersRenaming() {
    given("notes.txt")
    showExplorer()

    compose.onNodeWithText("notes.txt").performTouchInput { longClick() }

    compose.onNodeWithText("Rename").assertIsDisplayed()
  }

  /** The dialog opens with the stem selected, so typing replaces the name and keeps `.txt`. */
  @Test
  fun renamingARowMovesTheFileAndShowsTheNewName() {
    given("notes.txt")
    showExplorer()

    compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
    compose.onNodeWithText("Rename").performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput("kept")
    compose.onNodeWithText("Rename").performClick()

    waitForText("kept.txt")
    compose.runOnIdle { assertEquals(listOf("kept.txt"), temp.root.list()?.toList()) }
  }

  /**
   * A taken name is asked about rather than refused, which is the reference's one recoverable
   * failure: `renameFile` catches the 409 and offers `"%1" already exists, overwrite?`.
   */
  @Test
  fun renamingOntoATakenNameAsksBeforeReplacing() {
    given("notes.txt", "taken.txt")
    showExplorer()

    compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
    compose.onNodeWithText("Rename").performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput("taken")
    compose.onNodeWithText("Rename").performClick()

    waitForText("Overwrite")
    compose.onNodeWithText("\"taken.txt\" already exists, overwrite?").assertIsDisplayed()
  }

  /**
   * Delete asks first, and the question names what would go.
   *
   * `DirListing.delete` (`listing.ts:451-500`) puts the dialog in front of `_delete` and focuses
   * Cancel "to protect from accidental deletion"; a Compose dialog has no focused default, so the
   * protection here is that Cancel is the dismiss button and Delete is drawn in the error colour.
   */
  @Test
  fun deletingARowAsksFirstAndCancellingKeepsTheFile() {
    given("notes.txt")
    showExplorer()

    compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
    compose.onNodeWithText("Delete").performClick()
    compose.onNodeWithText("Are you sure you want to permanently delete: notes.txt?").assertIsDisplayed()
    compose.onNodeWithText("Cancel").performClick()

    compose.onNodeWithText("notes.txt").assertIsDisplayed()
    compose.runOnIdle { assertEquals(listOf("notes.txt"), temp.root.list()?.toList()) }
  }

  @Test
  fun confirmingRemovesTheRowAndTheFile() {
    given("notes.txt", "keep.txt")
    showExplorer()

    compose.onNodeWithText("notes.txt").performTouchInput { longClick() }
    compose.onNodeWithText("Delete").performClick()
    confirmDelete()

    waitUntilGone("notes.txt")
    compose.runOnIdle { assertEquals(listOf("keep.txt"), temp.root.list()?.toList()) }
  }

  /**
   * A folder with something in it is refused, and the explorer says so where it says everything
   * else - the server sharing this workspace refuses the same thing (`filemanager.py:607-613`).
   */
  @Test
  fun aFolderWithSomethingInItIsRefusedOutLoud() {
    given("reports/summary.ipynb")
    showExplorer()

    compose.onNodeWithText("reports").performTouchInput { longClick() }
    compose.onNodeWithText("Delete").performClick()
    confirmDelete()

    waitForText("reports")
    compose.runOnIdle { assertTrue(File(temp.root, "reports/summary.ipynb").exists()) }
  }
}
