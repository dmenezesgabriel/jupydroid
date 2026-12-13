package com.jupydroid.app.ui.spaces

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeSpaceRepository
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An act on the home - create, copy or run: the bar that shows it running, the
 * port's own message when it is refused, and the controls held meanwhile.
 */
@RunWith(AndroidJUnit4::class)
class SpaceActsTest : SpacesHomeFixture() {
  @Test
  fun theBarShowsWhileAnActRunsAndGoesWhenItEnds() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val model = show(gated)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(SPACES_BUSY).assertIsDisplayed()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(SPACES_BUSY).fetchSemanticsNodes().isEmpty()
    }
    compose.onNodeWithText(THESIS).assertIsDisplayed()
  }

  /**
   * A create is a ~14 s image copy, so its bar is determinate: the semantics carry the port's
   * fraction, which is what a flow can now catch that the old record-only create never drew.
   */
  @Test
  fun theBarShowsTheCopysFraction() {
    val copying = CopyingSpaceRepository(FakeSpaceRepository())
    val model = show(copying)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))).assertIsDisplayed()
    copying.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isNotEmpty() }
  }

  /** The port's message verbatim - it names the id at fault, which a generic "failed" would not. */
  @Test
  fun aRefusedActShowsThePortsOwnMessage() {
    val model = show(FakeSpaceRepository())

    compose.runOnIdle { model.delete("space-9") }

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("'space-9'", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("'space-9'", substring = true).assertIsDisplayed()
  }

  /** One act at a time: while one runs, the controls that would start another are held. */
  @Test
  fun theActControlsAreHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository(listOf(base, thesis)))
    val model = show(gated)

    compose.runOnIdle { model.create("Scratch") }

    compose.onNodeWithContentDescription(NEW_SPACE).assertIsNotEnabled()
    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(NEW_SPACE).assertIsEnabled()
  }

  /** Run is an act like the rest, and a server takes seconds to boot - so it is held with them. */
  @Test
  fun runIsHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val model = show(gated)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(runBase).assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(runBase).assertIsEnabled()
  }
}
