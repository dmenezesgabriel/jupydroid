package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.SidePanel
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.ui.assertReservesMinimumTouchTarget
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `workbench.view.search` - the box, what the walk found grouped by the file it was found in, and
 * the message above it.
 *
 * VS Code answers for both halves of this panel, JupyterLab registering no workspace search at all
 * (ADR-0062).
 */
@RunWith(AndroidJUnit4::class)
class SearchSidePanelTest : SearchPanelFixture() {
  @Test
  fun thePanelNamesItself() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithText(SidePanel.SEARCH.label).assertIsDisplayed()
  }

  /**
   * **An empty query is the box and nothing else**, which is the reference rather than an omission:
   * VS Code's search view with nothing typed draws its input and no message at all, so no
   * placeholder was invented for the empty panel.
   */
  @Test
  fun anEmptyBoxIsTheBoxAndNothingElse() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))

    compose.onNodeWithContentDescription(SEARCH_WORKSPACE_BOX).assertIsDisplayed()
    compose.onNodeWithText(NO_RESULTS_FOUND).assertDoesNotExist()
  }

  @Test
  fun aMatchIsShownUnderTheFileItIsIn() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "import os\nprint(cat)")))

    searchFor("cat", until = hasText("print(cat)"))

    compose.onNodeWithContentDescription(fileMatchLabel("notes.py", 1)).assertIsDisplayed()
    compose.onNodeWithText("print(cat)").assertIsDisplayed()
  }

  /** `buildResultCountMessage` - and its four arms, because "1 results in 1 files" is not English. */
  @Test
  fun theCountAboveTheTreeIsPluralisedTheReferencesFourWays() {
    show(FakeWorkspaceSearcher(mapOf("a.py" to "cat", "b.py" to "cat\ncat")))

    searchFor("cat", until = hasText(resultCountMessage(results = 3, files = 2)))

    compose.onNodeWithText(resultCountMessage(results = 3, files = 2)).assertIsDisplayed()
    assertEquals("1 result in 1 file", resultCountMessage(results = 1, files = 1))
    assertEquals("1 result in 2 files", resultCountMessage(results = 1, files = 2))
    assertEquals("2 results in 1 file", resultCountMessage(results = 2, files = 1))
  }

  /**
   * **The cap is drawn rather than silent**: the walk stops at
   * `search.maxResults` and the reference says so above the tree (`searchView.ts:1897-1899`).
   */
  @Test
  fun aWalkThatStoppedEarlySaysSoAboveTheTree() {
    show(CappedWorkspaceWalk())

    searchFor("cat", until = hasText(RESULTS_ARE_A_SUBSET))

    compose.onNodeWithText(RESULTS_ARE_A_SUBSET).assertIsDisplayed()
  }

  /** An ordinary search draws no warning, or the warning would mean nothing when it appeared. */
  @Test
  fun anOrdinarySearchDrawsNoCapWarning() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "cat")))

    searchFor("cat", until = hasText(resultCountMessage(results = 1, files = 1)))

    compose.onNodeWithText(RESULTS_ARE_A_SUBSET).assertDoesNotExist()
  }

  /** `noResultsFound` - said once the walk is over, and not while it is still running. */
  @Test
  fun aWalkThatFoundNothingSaysSo() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "dog")))

    searchFor("cat", until = hasText(NO_RESULTS_FOUND))

    compose.onNodeWithText(NO_RESULTS_FOUND).assertIsDisplayed()
  }

  /** A tap on a match opens the file it is in, at the line it is on. */
  @Test
  fun tappingAMatchOpensTheFileItIsIn() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "import os\nprint(cat)")))

    searchFor("cat", until = hasText("print(cat)"))
    compose.onNodeWithText("print(cat)").performClick()

    assertEquals(listOf("notes.py" to 2), opened)
  }

  /**
   * **Both rows reserve Material's 48dp**, which is the rule every tap target in this app follows -
   * and a result tree is the shape that makes *reserved* space rather than expanded space the thing
   * that matters. `MinimumTouchTarget`'s own doc says why: a clickable's hit area is expanded to
   * 48dp for free, but two neighbours in a `LazyColumn` both taking direct hits split the overlap,
   * and a file header sits directly above a match row.
   *
   * A match row is one line of `codeTextStyle` - 18sp - so left alone it reserves about 26dp.
   */
  @Test
  fun bothKindsOfResultRowReserveTheMinimumTouchTarget() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)")))

    searchFor("cat", until = hasText("print(cat)"))

    compose.onNodeWithContentDescription(fileMatchLabel("notes.py", 1)).assertReservesMinimumTouchTarget()
    compose.onNodeWithContentDescription(matchRowLabel(MatchedLine(line = 1, text = "print(cat)", range = 6..8)))
      .assertReservesMinimumTouchTarget()
  }
}
