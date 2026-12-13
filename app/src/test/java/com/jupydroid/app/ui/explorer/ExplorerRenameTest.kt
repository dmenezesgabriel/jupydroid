package com.jupydroid.app.ui.explorer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Renaming a row: the new name in place of the old, a refusal said out loud, and a
 * taken name asked about before anything is replaced.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerRenameTest : ExplorerViewModelFixture() {
  /**
   * A rename shows the new name where the old one was, in the directory being browsed.
   *
   * Re-listed rather than patched in place, for the reason every other mutation here re-lists: the
   * workspace is shared with the kernel, so the directory may have moved on for reasons of its own
   * and a re-read is the only honest answer.
   */
  @Test
  fun renamingShowsTheNewNameInPlaceOfTheOld() = runTest {
    given("reports/summary.ipynb")
    val viewModel = explorer()
    viewModel.open(viewModel.uiState.value.entries.single())

    viewModel.rename(viewModel.uiState.value.entries.single(), "final.ipynb")

    assertEquals(listOf("final.ipynb"), viewModel.uiState.value.entries.map { it.name })
    assertTrue(File(temp.root, "reports/final.ipynb").exists())
  }

  /** An invalid name is refused and said out loud, and nothing on disk moves. */
  @Test
  fun aRefusedRenameIsReportedAndChangesNothing() = runTest {
    given("notes.txt")
    val viewModel = explorer()

    viewModel.rename(viewModel.uiState.value.entries.single(), "a/b")

    assertTrue("expected the refusal to be reported", viewModel.uiState.value.error != null)
    assertEquals(listOf("notes.txt"), viewModel.uiState.value.entries.map { it.name })
  }

  /**
   * A taken name is a question, not an error - which is the one refusal the user can resolve.
   *
   * `renameFile` catches only a 409 and asks `"%1" already exists, overwrite?`; anything else
   * rethrows (`docmanager/src/dialogs.ts`). So this must not land in `error`, where nothing can be
   * answered.
   */
  @Test
  fun aTakenNameAsksBeforeItReplacesAnything() = runTest {
    given("notes.txt", "taken.txt")
    val viewModel = explorer()

    viewModel.rename(viewModel.uiState.value.entries.first { it.name == "notes.txt" }, "taken.txt")

    assertEquals("taken.txt", viewModel.uiState.value.nameTaken)
    assertNull(viewModel.uiState.value.error)
    assertTrue("nothing may move before the answer", File(temp.root, "notes.txt").exists())
  }

  @Test
  fun answeringYesReplacesTheFileAndLeavesOne() = runTest {
    given("notes.txt", "taken.txt")
    val viewModel = explorer()
    File(temp.root, "notes.txt").writeText("the one that survives")
    viewModel.rename(viewModel.uiState.value.entries.first { it.name == "notes.txt" }, "taken.txt")

    viewModel.answerOverwrite(accepted = true)

    assertEquals(listOf("taken.txt"), viewModel.uiState.value.entries.map { it.name })
    assertEquals("the one that survives", File(temp.root, "taken.txt").readText())
    assertNull(viewModel.uiState.value.nameTaken)
  }

  /**
   * **The overwrite question is answered by its dialog, not by a re-list.** `listingOf` builds a
   * fresh state so nothing stale survives a navigation - but `nameTaken` is not stale state, it
   * is an unanswered question, and `KeepTheListingFresh` ticks whether or not a dialog is up.
   * One tick used to drop the ask the user had not answered; the reference's `showDialog` waits
   * for its button for as long as that takes (`docmanager/src/dialogs.ts`). The ask that
   * survives must still be *answerable* - `renamingPath` outlives it for exactly that.
   */
  @Test
  fun aPollDoesNotRetractTheOverwriteQuestion() = runTest {
    given("notes.txt", "taken.txt")
    File(temp.root, "notes.txt").writeText("the one that survives")
    val viewModel = explorer()
    viewModel.rename(viewModel.uiState.value.entries.first { it.name == "notes.txt" }, "taken.txt")

    viewModel.refresh()

    assertEquals("taken.txt", viewModel.uiState.value.nameTaken)
    viewModel.answerOverwrite(accepted = true)
    assertNull(viewModel.uiState.value.nameTaken)
    assertEquals("the one that survives", File(temp.root, "taken.txt").readText())
  }

  @Test
  fun answeringNoLeavesBothFilesAlone() = runTest {
    given("notes.txt", "taken.txt")
    val viewModel = explorer()
    viewModel.rename(viewModel.uiState.value.entries.first { it.name == "notes.txt" }, "taken.txt")

    viewModel.answerOverwrite(accepted = false)

    assertEquals(listOf("notes.txt", "taken.txt"), viewModel.uiState.value.entries.map { it.name })
    assertNull(viewModel.uiState.value.nameTaken)
  }
}
