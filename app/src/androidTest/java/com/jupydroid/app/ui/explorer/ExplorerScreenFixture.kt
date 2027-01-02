package com.jupydroid.app.ui.explorer

import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeExplorerSettingsRepository
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeRecentDocumentsRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.ExplorerSettings
import com.jupydroid.app.domain.model.RecentDocument
import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import com.jupydroid.app.theme.JupydroidTheme
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * What every explorer-screen suite needs before it can state one behaviour: the
 * composition rule, the temporary workspace, and the listing drawn over it.
 *
 * A base class rather than a function file because what is shared is stateful: the two
 * rules, and the seeded disk each case reads.
 */
open class ExplorerScreenFixture {
  @get:Rule val compose = createComposeRule()

  @get:Rule val temp = TemporaryFolder()

  internal fun showExplorer(
    onOpenFile: (WorkspaceEntry) -> Unit = {},
    onBack: (() -> Unit)? = {},
    onOpenRecent: (String) -> Unit = {},
    recents: List<RecentDocument> = emptyList(),
    // Open unless a test says otherwise: most cases here are about what an open section offers.
    explorerSettings: ExplorerSettingsRepository =
      FakeExplorerSettingsRepository(ExplorerSettings(recentsCollapsed = false)),
  ) {
    compose.setContent {
      JupydroidTheme {
        ExplorerScreen(
          setup = ExplorerScreenSetup(
            workspaceRepository = DiskWorkspaceRepository(temp.root),
            workspaceFiles = DiskWorkspaceFiles(temp.root),
            // Explore, don't create: this test keeps its view-model noise out and a FakeWorkspace
            // would eat `WorkspaceEntry` rows. The repository is unused by the screen save to
            // construct the ViewModel, so the DiskNotebookRepository(temp.root) is inert here.
            notebookRepository = DiskNotebookRepository(temp.root),
            kernelSpecs = FakeKernelSpecs(),
            space = BASE_SPACE,
            recentDocuments = FakeRecentDocumentsRepository(recents),
            explorerSettings = explorerSettings,
          ),
          asks = ExplorerScreenAsks(onOpenFile = onOpenFile, onOpenRecent = onOpenRecent, onBack = onBack),
        )
      }
    }
    waitForAnyRow()
  }

  internal fun waitForAnyRow() = compose.waitUntil(TIMEOUT_MILLIS) {
    compose.onAllNodesWithText("Workspace").fetchSemanticsNodes().isNotEmpty()
  }

  /**
   * The dialog's button, not its title - both say "Delete".
   *
   * That is the reference's doing rather than ours: `DirListing.delete` titles the dialog with the
   * action name and labels the accept button with it too (`listing.ts:483-495`).
   */
  internal fun confirmDelete() = compose.onAllNodesWithText("Delete").filterToOne(hasClickAction()).performClick()

  internal fun waitForText(text: String) = compose.waitUntil(TIMEOUT_MILLIS) {
    compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
  }

  internal fun waitUntilGone(text: String) = compose.waitUntil(TIMEOUT_MILLIS) {
    compose.onAllNodesWithText(text).fetchSemanticsNodes().isEmpty()
  }

  internal fun given(vararg paths: String) {
    paths.forEach { path ->
      val file = File(temp.root, path)
      if (path.endsWith("/")) {
        file.mkdirs()
        return@forEach
      }
      val parent = file.parentFile
      parent?.mkdirs()
      file.writeText("x")
    }
  }

  internal companion object {
    const val TIMEOUT_MILLIS = 5_000L

    /** Longer than one refresh interval, so a poll has a turn before this gives up. */
    const val POLL_TIMEOUT_MILLIS = 30_000L
    const val RECENTS_HEADING = "Recent"

    /**
     * The one recent the collapse cases seed - a path **outside** the listing on purpose: the
     * seeded file is a row of its own below, so a recent naming it could never be asserted gone.
     */
    const val RECENT_ROW = "reports/summary.ipynb"

    /** The section's overflow, named for the surface it acts on as every other menu here is. */
    const val RECENTS_ACTIONS = "Recent actions"

    /** `docmanager:clear-recents`' own label (`docmanager-extension/src/recents.ts:73`). */
    const val CLEAR_RECENTS = "Clear Recent Documents"

    /** What the heading says it is doing, in the two states the reference's aria-expanded has. */
    const val EXPANDED = "Expanded"
    const val COLLAPSED = "Collapsed"
  }
}
