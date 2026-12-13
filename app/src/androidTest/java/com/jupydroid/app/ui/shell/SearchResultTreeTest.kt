package com.jupydroid.app.ui.shell

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.ui.setThemedContent
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The result tree: a file arrives open and folds, a hit names its cell or its line,
 * and what was found survives the panel leaving composition.
 */
@RunWith(AndroidJUnit4::class)
class SearchResultTreeTest : SearchPanelFixture() {
  /**
   * **What a walk found outlives the panel leaving composition**, which is what the shell's rail
   * does to it every time a reader looks at the file browser and comes back.
   *
   * It is a property of *where the ViewModel is scoped* rather than of anything the panel does -
   * `viewModel { }` resolves the host's `ViewModelStore`, which removing the composable does not
   * touch. Pinned here rather than in `SidePaneNavigationTest`, whose own doc records why: under
   * `ForcedSize` that pane lays out at zero height, so a result row there cannot be read at all.
   */
  @Test
  fun whatWasFoundSurvivesThePanelLeavingComposition() {
    val showing = mutableStateOf(true)
    val replace = WorkspaceReplace(OpenDocuments(), FakeNotebookRepository(), FakeWorkspaceRepository())
    compose.setThemedContent {
      if (showing.value) {
        SearchSidePanel(
          searcher = FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)")),
          replace = replace,
          onOpenMatch = ::recordMatch,
        )
      }
    }

    searchFor("cat", until = hasText("print(cat)"))
    showing.value = false
    compose.onNodeWithContentDescription(SEARCH_WORKSPACE_BOX).assertDoesNotExist()
    showing.value = true

    // No second search: the box is not typed into again, so anything on screen came back with the
    // ViewModel rather than being found afresh.
    compose.waitUntil(WALK_TIMEOUT_MILLIS) {
      compose.onAllNodes(hasText("print(cat)")).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithContentDescription(SEARCH_WORKSPACE_BOX).assertTextEquals("cat")
  }

  /** `collapseResults: alwaysExpand` - a file arrives open, and its header is what folds it. */
  @Test
  fun aFileArrivesExpandedAndItsHeaderFoldsIt() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)")))

    searchFor("cat", until = hasText("print(cat)"))
    compose.onNodeWithText("print(cat)").assertIsDisplayed()

    compose.onNodeWithContentDescription(fileMatchLabel("notes.py", 1)).performClick()
    compose.onNodeWithText("print(cat)").assertDoesNotExist()
  }

  /**
   * **A notebook hit names its cell**, which is what a notebook row needs and a file row does not:
   * `search.showLineNumbers` is false, so a row draws its line and nothing else - and in a notebook
   * "line 1" belongs to as many lines as there are cells.
   *
   * **Named in the label rather than drawn as a level**, which is the reference's own presentation:
   * `searchResultsView.ts` has no notebook branch at all, and the cell rides on `MatchInNotebook`'s
   * id (`notebookSearchModel.ts:35`). A third tree level would spend indentation the 360dp panel
   * needs for the code, which is why `FolderMatchRenderer`'s folder level was declined too.
   */
  @Test
  fun aNotebookHitNamesTheCellItIsIn() {
    show(NotebookWorkspaceWalk())

    searchFor("cat", until = hasText("print(cat)"))

    compose.onNodeWithContentDescription("Cell 2, line 1, print(cat)").assertIsDisplayed()
  }

  /** A plain file's row is unchanged - there is no cell to name, and none is invented. */
  @Test
  fun aPlainFilesHitStillNamesOnlyItsLine() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)")))

    searchFor("cat", until = hasText("print(cat)"))

    compose.onNodeWithContentDescription("Line 1, print(cat)").assertIsDisplayed()
  }
}
