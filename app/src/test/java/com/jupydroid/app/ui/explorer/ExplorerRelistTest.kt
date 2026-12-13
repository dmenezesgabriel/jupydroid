package com.jupydroid.app.ui.explorer

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Listing beside navigation: a listing in flight does not overwrite where the reader
 * just went, and a rename or delete that lands mid-navigation relists the new place.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerRelistTest : ExplorerViewModelFixture() {
  /**
   * **A poll that started before a navigation must not land on top of it** - found on the tablet,
   * where the notebook's breadcrumb is the first thing that navigates this browser from
   * outside it. Coming back into composition restarts `KeepTheListingFresh`, which calls
   * [ExplorerViewModel.refresh] at once; that re-lists whatever path is on screen, and it was
   * racing the crumb's own `goTo`. Two listings, whichever finished last winning, and the frame
   * showed the browser still standing in the folder the crumb had just left.
   */
  @Test
  fun aListingAlreadyInFlightDoesNotOverwriteWhereWeJustWent() = runTest {
    given("At Root.ipynb", "reports/Nested.ipynb")
    val viewModel = explorer(workspace = SlowListingWorkspaceRepository(disk(), slowPath = "reports"))
    viewModel.goTo("reports")

    // The poll reads the path on screen - "reports" - and its listing is the slow one, so it is
    // still in flight when the crumb navigates away.
    viewModel.refresh()
    viewModel.goTo("")
    advanceUntilIdle()

    assertEquals("", viewModel.uiState.value.path)
    assertEquals(listOf("reports", "At Root.ipynb"), viewModel.uiState.value.entries.map { it.name })
  }

  /**
   * **A file act that finishes mid-navigation re-lists where the user is going**, not the
   * directory still on screen. `move`'s re-list read `_uiState.value.path`, which trails
   * `browsing` while a listing is in flight - the same gap `refresh` reads `browsing` for - so a
   * rename answered while the crumb's listing was on its way cancelled that listing, re-listed
   * the directory just left, and left the browser standing there.
   */
  @Test
  fun aRenameFinishedMidNavigationRelistsWhereWeAreGoing() = runTest {
    given("At Root.ipynb", "reports/Nested.ipynb")
    val viewModel = explorer(workspace = SlowListingWorkspaceRepository(disk(), slowPath = "reports"))
    val entry = viewModel.uiState.value.entries.first { it.name == "At Root.ipynb" }
    viewModel.goTo("reports")

    viewModel.rename(entry, "Renamed.ipynb")
    advanceUntilIdle()

    assertEquals("reports", viewModel.uiState.value.path)
    assertEquals(listOf("Nested.ipynb"), viewModel.uiState.value.entries.map { it.name })
    assertTrue(File(temp.root, "Renamed.ipynb").exists())
  }

  /** The same for `relistAfter`'s arm - a delete landing while the listing is in flight. */
  @Test
  fun aDeleteFinishedMidNavigationRelistsWhereWeAreGoing() = runTest {
    given("At Root.ipynb", "reports/Nested.ipynb")
    val viewModel = explorer(workspace = SlowListingWorkspaceRepository(disk(), slowPath = "reports"))
    val entry = viewModel.uiState.value.entries.first { it.name == "At Root.ipynb" }
    viewModel.goTo("reports")

    viewModel.delete(entry)
    advanceUntilIdle()

    assertEquals("reports", viewModel.uiState.value.path)
    assertEquals(listOf("Nested.ipynb"), viewModel.uiState.value.entries.map { it.name })
  }

  /**
   * **And a cancelled listing says nothing to the user**, which the test above cannot catch.
   *
   * `runCatching` catches `CancellationException` like any other throwable, so cancelling the
   * in-flight listing wrote its own cancellation into the state as a failure: the browser drew
   * *"StandaloneCoroutine was cancelled"* in `colorScheme.error` across the top of the file list.
   * Every assertion above holds
   * while that banner is up, because none of them reads `error` - it was found by looking at a
   * frame the flow it belongs to had reported green.
   *
   * **Driven by a repository that cancels rather than by a race**, because the race is not
   * reproducible on a virtual scheduler: `advanceUntilIdle` resumes a cancelled `delay` at once,
   * so the error write lands *before* the newer listing's and is overwritten. On a device the
   * order is the other way round - `DiskWorkspaceRepository.list` is a `withContext(ioDispatcher)`
   * (`:39`), which throws its `CancellationException` when the block *finishes*, by which time the
   * newer listing has already written a clean state and `copy(error = …)` puts the banner back on
   * top of it. What is pinned here is the rule that makes the ordering stop mattering: a
   * cancellation is this ViewModel's own doing - the newer navigation winning, which
   * [aListingAlreadyInFlightDoesNotOverwriteWhereWeJustWent] exists to make happen - and there is
   * nothing to tell anyone about.
   */
  @Test
  fun aCancelledListingIsNotReportedAsAFailure() = runTest {
    given("At Root.ipynb")
    val viewModel = explorer(workspace = CancellingWorkspaceRepository(disk()))

    viewModel.goTo("reports")
    advanceUntilIdle()

    assertNull("a cancelled listing is not a failure to report", viewModel.uiState.value.error)
  }

  /** And a listing that fails for a real reason still says so - the guard must not eat those. */
  @Test
  fun aListingThatReallyFailedIsStillReported() = runTest {
    given("At Root.ipynb")
    val viewModel = explorer()

    viewModel.goTo("nowhere")
    advanceUntilIdle()

    assertNotNull("a real failure is still the user's to see", viewModel.uiState.value.error)
  }

  /** And the poll itself still re-lists, rather than being cancelled into doing nothing. */
  @Test
  fun refreshingStillRelistsWhereWeAre() = runTest {
    given("reports/Nested.ipynb")
    val viewModel = explorer()
    viewModel.goTo("reports")

    File(temp.root, "reports/Later.ipynb").writeText("x")
    viewModel.refresh()
    advanceUntilIdle()

    assertEquals("reports", viewModel.uiState.value.path)
    assertEquals(listOf("Later.ipynb", "Nested.ipynb"), viewModel.uiState.value.entries.map { it.name })
  }
}
