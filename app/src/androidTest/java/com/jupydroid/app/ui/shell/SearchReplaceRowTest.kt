package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.ui.assertIsAtLeastMinimumTouchTarget
import com.jupydroid.app.ui.assertReservesMinimumTouchTarget
import com.jupydroid.app.ui.editor.HIDE_REPLACE
import com.jupydroid.app.ui.editor.PRESERVE_CASE
import com.jupydroid.app.ui.editor.REPLACE_VERBATIM
import com.jupydroid.app.ui.editor.SHOW_REPLACE
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The replace row behind the box's chevron: its toggle, its preserve-case switch, and
 * the two controls a finger has to hit.
 */
@RunWith(AndroidJUnit4::class)
class SearchReplaceRowTest : SearchPanelFixture() {
  /**
   * **The replace row is behind the chevron, and closed is where it starts** -
   * `.replace-container.disabled` until `onToggleReplaceButton` opens it (`searchWidget.ts:553`,
   * `:600-616`). The chevron itself is always drawn, because a disclosure with nothing to tap is
   * not one.
   */
  @Test
  fun theReplaceRowIsBehindTheChevronAndClosedToStartWith() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(REPLACE_IN_WORKSPACE_BOX).assertDoesNotExist()

    compose.onNodeWithContentDescription(SHOW_REPLACE).performClick()

    compose.onNodeWithContentDescription(REPLACE_IN_WORKSPACE_BOX).assertIsDisplayed()
    compose.onNodeWithContentDescription(PRESERVE_CASE).assertIsDisplayed()
  }

  /** The chevron names what a tap will do, like every toggle here - see [aToggleNamesItselfByWhatItWillDoNext]. */
  @Test
  fun theReplaceChevronNamesItselfByWhatItWillDoNext() {
    show(FakeWorkspaceSearcher())

    compose.onNodeWithContentDescription(SHOW_REPLACE).performClick()

    compose.onNodeWithContentDescription(HIDE_REPLACE).assertIsDisplayed()
    compose.onNodeWithContentDescription(SHOW_REPLACE).assertDoesNotExist()
  }

  /** And so does preserve case, which is `ReplaceInput`'s own toggle rather than a query flag. */
  @Test
  fun preserveCaseNamesItselfByWhatItWillDoNext() {
    show(FakeWorkspaceSearcher())
    compose.onNodeWithContentDescription(SHOW_REPLACE).performClick()

    compose.onNodeWithContentDescription(PRESERVE_CASE).performClick()

    compose.onNodeWithContentDescription(REPLACE_VERBATIM).assertIsDisplayed()
    compose.onNodeWithContentDescription(PRESERVE_CASE).assertDoesNotExist()
  }

  /**
   * Both controls on the row are targets a thumb can hit, **asserted the way each one can be**.
   *
   * The toggle is a bare `clickable` sized to 48dp, so it can be held to the stronger claim -
   * reserved layout, which is the part that regresses when a neighbour claims the pixels. The
   * chevron is an `IconButton`, whose merged semantics node is the 40dp `clickable` *inside*
   * `minimumInteractiveComponentSize()`; that reservation carries no semantics of its own, so the
   * strong assertion reads 40dp against a control that is correct. `MinimumTouchTarget.kt` states
   * exactly this, and `KernelIndicatorTest` is the precedent - the first run of this test asserted
   * the wrong one of the two and went red at 40dp, which is the helper's own documented case.
   */
  @Test
  fun bothControlsOnTheReplaceRowAreBigEnoughToHit() {
    show(FakeWorkspaceSearcher())
    compose.onNodeWithContentDescription(SHOW_REPLACE).performClick()

    compose.onNodeWithContentDescription(PRESERVE_CASE).assertReservesMinimumTouchTarget()
    compose.onNodeWithContentDescription(HIDE_REPLACE).assertIsAtLeastMinimumTouchTarget(compose.density)
  }
}
