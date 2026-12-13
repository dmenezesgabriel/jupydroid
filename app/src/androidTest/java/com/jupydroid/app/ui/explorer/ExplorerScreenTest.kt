package com.jupydroid.app.ui.explorer

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The explorer on a device: rows that can be read and tapped, and a breadcrumb that gets back.
 *
 * `ExplorerViewModelTest` argues what is listed and where "up" goes; what it cannot answer is
 * whether any of it is on screen and reachable by a finger.
 */
@RunWith(AndroidJUnit4::class)
class ExplorerScreenTest : ExplorerScreenFixture() {
  /**
   * Every row says when it was last modified.
   *
   * This is where A6's rule lives now that Recents is a history: `DirListing` shows a
   * `last_modified` column by default (`listing.ts:259-261`), humanized. A file written moments
   * ago reads as "just now".
   */
  @Test
  fun everyRowShowsWhenItWasLastModified() {
    given("notes.txt")
    showExplorer()

    waitForText("just now")
    compose.onNodeWithText("just now").assertIsDisplayed()
  }

  /**
   * A file this app did not write appears without the screen being touched.
   *
   * The workspace is the kernel's `HOME`, so a cell calling `open(..., 'w')` puts a file
   * in the directory being browsed and nothing tells the listing. The reference answers exactly
   * this with a poll - `FileBrowserModel` runs `cd('.')` on a `Poll` at
   * `DEFAULT_REFRESH_INTERVAL = 10000` with `standby: 'when-hidden'`
   * (`packages/filebrowser/src/model.ts:26,97-106`) - because its own `fileChanged` signal only
   * ever reports changes the *client* made.
   *
   * Nothing is tapped here on purpose: a refresh that needed an interaction would not be the
   * behaviour the reference has.
   */
  @Test
  fun aFileWrittenBySomethingElseAppearsWithoutTouchingTheScreen() {
    given("notes.txt")
    showExplorer()
    compose.onNodeWithText("notes.txt").assertIsDisplayed()

    File(temp.root, "written_by_a_cell.csv").writeText("region,amount")

    compose.waitUntil(POLL_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("written_by_a_cell.csv").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("written_by_a_cell.csv").assertIsDisplayed()
  }

  /** The other half of the same rule: something removed elsewhere stops being listed. */
  @Test
  fun aFileRemovedBySomethingElseStopsBeingListed() {
    given("notes.txt", "removed_by_a_cell.txt")
    showExplorer()
    compose.onNodeWithText("removed_by_a_cell.txt").assertIsDisplayed()

    assertTrue(File(temp.root, "removed_by_a_cell.txt").delete())

    compose.waitUntil(POLL_TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("removed_by_a_cell.txt").fetchSemanticsNodes().isEmpty()
    }
  }

  @Test
  fun itListsTheWorkspace() {
    given("notes.txt", "reports/")
    showExplorer()

    compose.onNodeWithText("reports").assertIsDisplayed()
    compose.onNodeWithText("notes.txt").assertIsDisplayed()
  }

  @Test
  fun tappingADirectoryShowsWhatIsInside() {
    given("reports/summary.ipynb")
    showExplorer()

    compose.onNodeWithText("reports").performClick()

    waitForText("summary.ipynb")
    compose.onNodeWithText("summary.ipynb").assertIsDisplayed()
  }

  /** The crumb for an ancestor is a target, which is what makes the breadcrumb navigation. */
  @Test
  fun tappingACrumbGoesBackToThatDirectory() {
    given("reports/summary.ipynb", "notes.txt")
    showExplorer()
    compose.onNodeWithText("reports").performClick()
    waitForText("summary.ipynb")

    compose.onNodeWithText("Workspace").performClick()

    waitForText("notes.txt")
    compose.onNodeWithText("notes.txt").assertIsDisplayed()
  }

  /**
   * A directory and a file are told apart without reading the name.
   *
   * The reference distinguishes them with an icon per file type
   * (`packages/filebrowser/src/listing.ts` via the icon registry), which is what a scanning eye
   * uses; the content description is what a screen reader uses instead.
   */
  @Test
  fun aDirectoryAndAFileAreDistinguishable() {
    given("reports/", "notes.txt")
    showExplorer()

    compose.onNodeWithContentDescription("Folder").assertIsDisplayed()
    compose.onNodeWithContentDescription("File").assertIsDisplayed()
  }

  @Test
  fun tappingAFileReportsIt() {
    given("notes.txt")
    val opened = mutableListOf<String>()
    showExplorer(onOpenFile = { opened += it.path })

    compose.onNodeWithText("notes.txt").performClick()

    compose.runOnIdle { assertEquals(listOf("notes.txt"), opened) }
  }

  /**
   * No back arrow when there is nowhere to go back to.
   *
   * The explorer is the first screen, so this is its only shape - a bar that kept an
   * arrow would offer a route out of the screen the app opens on.
   */
  @Test
  fun theBackArrowIsAbsentWhenTheExplorerIsTheRoot() {
    given("notes.txt")
    showExplorer(onBack = null)

    compose.onAllNodesWithContentDescription("Back to recents").assertCountEquals(0)
  }
}
