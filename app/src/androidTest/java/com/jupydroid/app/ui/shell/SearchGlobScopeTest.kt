package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The include and exclude globs behind the box's `...`, and what they narrow the walk
 * to when they are given.
 */
@RunWith(AndroidJUnit4::class)
class SearchGlobScopeTest : SearchPanelFixture() {
  /**
   * **The two glob boxes are behind the `…`, and closed is where they start** - `.file-types` is
   * `display: none` until `.query-details` gains `.more` (`searchview.css:135-146`), and
   * `queryDetailsExpanded` is unset on a fresh view (`searchView.ts:500`). Their headings are the
   * reference's own, *"files to include"* and *"files to exclude"* (`searchView.ts:538,564`).
   */
  @Test
  fun theGlobBoxesAreBehindTheEllipsisAndClosedToStartWith() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(FILES_TO_INCLUDE).assertDoesNotExist()
    compose.onNodeWithContentDescription(FILES_TO_EXCLUDE).assertDoesNotExist()

    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()

    compose.onNodeWithContentDescription(FILES_TO_INCLUDE).assertIsDisplayed()
    compose.onNodeWithContentDescription(FILES_TO_EXCLUDE).assertIsDisplayed()
  }

  /** The `…` names what a tap will do, like every other toggle here - see [aToggleNamesItselfByWhatItWillDoNext]. */
  @Test
  fun theEllipsisNamesItselfByWhatItWillDoNext() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()

    compose.onNodeWithContentDescription(HIDE_SEARCH_DETAILS).assertIsDisplayed()
    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).assertDoesNotExist()
  }

  /**
   * **Opening the details puts the cursor in the include box**, which is `toggleQueryDetails`'s own
   * `moveFocus` - `this.inputPatternIncludes.focus()` on the forward path (`searchView.ts:1499-1505`).
   * You tapped `…` to type a glob; landing anywhere else is a second tap for nothing.
   */
  @Test
  fun openingTheDetailsPutsTheCursorInTheIncludeBox() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()

    compose.onNodeWithContentDescription(FILES_TO_INCLUDE).assertIsFocused()
  }

  /**
   * **One node answers to each heading, and a flow is what found otherwise.** The reference gives
   * the input an `ariaLabel` equal to the `h4` above it (`searchView.ts:542`) - two nodes, one name,
   * which in a browser is harmless and here is not: `search-scope` tapped *"files to exclude"*
   * and landed on the **label**, so the glob went into the include box and the flow failed one
   * assertion later against a count that was right for what had actually been typed.
   *
   * The heading is drawn and cleared out of the tree; the field carries the name, which is the same
   * split the reference means.
   */
  @Test
  fun eachGlobHeadingNamesExactlyOneNode() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()

    listOf(FILES_TO_INCLUDE, FILES_TO_EXCLUDE).forEach { heading ->
      assertEquals(1, compose.onAllNodes(hasContentDescription(heading)).fetchSemanticsNodes().size)
      assertEquals(0, compose.onAllNodes(hasText(heading)).fetchSemanticsNodes().size)
    }
  }

  /** An include reaches the walk: `*.py` leaves the notebook-adjacent `.md` out of the answer. */
  @Test
  fun anIncludeNarrowsWhatTheWalkReaches() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)", "readme.md" to "a cat")))

    searchFor("cat", until = hasText(resultCountMessage(results = 2, files = 2)))
    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()
    compose.onNodeWithContentDescription(FILES_TO_INCLUDE).performTextInput("*.py")

    // The count first, because it is what says the walk narrowed rather than merely finished.
    scrollToSettled(hasText(resultCountMessage(results = 1, files = 1)))
    scrollToSettled(hasContentDescription(fileMatchLabel("notes.py", 1)))
    compose.onNodeWithContentDescription(fileMatchLabel("notes.py", 1)).assertIsDisplayed()
  }

  /** And an exclude, which is the other box and the other half of `commonQuery`. */
  @Test
  fun anExcludeLeavesItsFolderOutOfWhatTheWalkReaches() {
    show(FakeWorkspaceSearcher(mapOf("notes.py" to "print(cat)", "reports/analysis.py" to "a cat")))

    searchFor("cat", until = hasText(resultCountMessage(results = 2, files = 2)))
    compose.onNodeWithContentDescription(SHOW_SEARCH_DETAILS).performClick()
    compose.onNodeWithContentDescription(FILES_TO_EXCLUDE).performTextInput("reports")

    scrollToSettled(hasText(resultCountMessage(results = 1, files = 1)))
    scrollToSettled(hasContentDescription(fileMatchLabel("notes.py", 1)))
    compose.onNodeWithContentDescription(fileMatchLabel("notes.py", 1)).assertIsDisplayed()
  }
}
