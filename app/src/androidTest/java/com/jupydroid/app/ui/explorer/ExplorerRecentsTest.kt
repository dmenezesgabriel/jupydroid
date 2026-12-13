package com.jupydroid.app.ui.explorer

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeExplorerSettingsRepository
import com.jupydroid.app.domain.model.RecentDocument
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Recents section above the explorer's listing: what it holds, how its heading
 * folds it, and what its overflow clears.
 */
@RunWith(AndroidJUnit4::class)
class ExplorerRecentsTest : ExplorerScreenFixture() {
  /**
   * The section is on screen at the root, and it is what the app now opens on.
   *
   * `ExplorerViewModelTest` argues what belongs in the list; only a device can say whether a finger
   * finds it above the listing.
   */
  @Test
  fun theRootShowsRecentsAboveTheListing() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument("notes.txt", WorkspaceEntryKind.FILE)))

    waitForText(RECENTS_HEADING)
    compose.onNodeWithText(RECENTS_HEADING).assertIsDisplayed()
  }

  /** Nothing opened yet, so no heading for an empty section - a label over nothing is noise. */
  @Test
  fun aWorkspaceWithNothingOpenedShowsNoRecentsHeading() {
    given("notes.txt")
    showExplorer()

    compose.onAllNodesWithText(RECENTS_HEADING).assertCountEquals(0)
  }

  @Test
  fun tappingARecentOpensIt() {
    given("reports/summary.ipynb")
    var opened: String? = null
    showExplorer(
      onOpenRecent = { opened = it },
      recents = listOf(RecentDocument("reports/summary.ipynb", WorkspaceEntryKind.FILE)),
    )
    waitForText(RECENTS_HEADING)

    // The recent row carries the whole path; the listing below shows `reports` as a folder row,
    // so matching the bare name would find the wrong node.
    compose.onNodeWithText("reports/summary.ipynb").performClick()

    assertEquals("reports/summary.ipynb", opened)
  }

  /**
   * `docmanager:clear-recents`, now behind the section's own overflow rather than beside its
   * heading - the reference's view-pane header puts its secondary actions in a `…` menu
   * (`viewPane.ts:693`, `toolbar.ts:135`), and the heading itself is the collapse.
   */
  @Test
  fun theSectionCanBeClearedFromItsOverflow() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument("notes.txt", WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)

    compose.onNodeWithContentDescription(RECENTS_ACTIONS).performClick()
    compose.onNodeWithText(CLEAR_RECENTS).performClick()

    waitUntilGone(RECENTS_HEADING)
  }

  /**
   * A store nobody has written arrives shut: the heading is there to press and the rows are not,
   * as the reference's secondary Explorer views arrive (Outline's and Timeline's `collapsed: true`).
   */
  @Test
  fun aFreshExplorerShowsTheHeadingShutAndNoRows() {
    given("notes.txt")
    showExplorer(
      recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)),
      explorerSettings = FakeExplorerSettingsRepository(),
    )
    waitForText(RECENTS_HEADING)

    compose.onNodeWithText(RECENTS_HEADING).assertIsDisplayed()
    compose.onAllNodesWithText(RECENT_ROW).assertCountEquals(0)
  }

  /**
   * The heading collapses the section, and **from anywhere on its row** - the reference toggles on
   * a click or a tap anywhere in the header, not on the chevron alone
   * (`paneview.ts:285-292`).
   */
  @Test
  fun tappingTheHeadingHidesTheRowsAndKeepsTheHeading() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)

    compose.onNodeWithText(RECENTS_HEADING).performClick()

    waitUntilGone(RECENT_ROW)
    compose.onNodeWithText(RECENTS_HEADING).assertIsDisplayed()
  }

  /** `setExpanded(!isExpanded())`: the same row brings the rows back. */
  @Test
  fun tappingTheHeadingAgainBringsTheRowsBack() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)
    compose.onNodeWithText(RECENTS_HEADING).performClick()
    waitUntilGone(RECENT_ROW)

    compose.onNodeWithText(RECENTS_HEADING).performClick()

    waitForText(RECENT_ROW)
  }

  /**
   * What the section is doing, said to a screen reader - the reference's header is a `role=button`
   * carrying an aria-expanded state (`paneview.ts:261-263`), which is what this maps onto. The
   * chevron's own glyph is evidence, not an assertion: no instrumented test can read a vector.
   */
  @Test
  fun theHeadingSaysWhetherItIsOpenOrShut() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)
    compose.onNodeWithText(RECENTS_HEADING).assert(hasStateDescription(EXPANDED))

    compose.onNodeWithText(RECENTS_HEADING).performClick()

    compose.onNodeWithText(RECENTS_HEADING).assert(hasStateDescription(COLLAPSED))
  }

  /**
   * And the state is an *action*, not only a label: TalkBack offers "expand" on a shut section and
   * "collapse" on an open one, which is what the reference's aria-expanded amounts to for a screen
   * reader. Asserted because the KDoc claims it and nothing else could check it.
   */
  @Test
  fun theHeadingOffersTheActionThatMatchesItsState() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)
    compose.onNodeWithText(RECENTS_HEADING).assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Collapse))

    compose.onNodeWithText(RECENTS_HEADING).performClick()

    compose.onNodeWithText(RECENTS_HEADING).assert(SemanticsMatcher.keyIsDefined(SemanticsActions.Expand))
  }

  /**
   * A shut section offers no actions, which is the reference's own rule rather than a simplification
   * - every CSS rule that reveals a pane header's actions requires `.expanded`
   * (`paneview.css:79-82`, `paneviewlet.css:26-27`).
   */
  @Test
  fun aCollapsedSectionOffersNoActions() {
    given("notes.txt")
    showExplorer(recents = listOf(RecentDocument(RECENT_ROW, WorkspaceEntryKind.FILE)))
    waitForText(RECENTS_HEADING)

    compose.onNodeWithText(RECENTS_HEADING).performClick()

    waitUntilGone(RECENT_ROW)
    compose.onAllNodesWithContentDescription(RECENTS_ACTIONS).assertCountEquals(0)
  }
}
