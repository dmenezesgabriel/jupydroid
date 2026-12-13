package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.extension.api.RENAME_FIELD_TAG
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Creating, renaming and deleting a Space by name: base's name and existence locked, and a delete
 * that asks first and shows the act running before the row goes.
 *
 * What a row reads is `SpacesListingTest`'s and the bar an act runs under `SpaceActsTest`'s; what
 * the ViewModel decides - order, one act at a time, re-listing - is `SpacesViewModelTest`'s. This
 * holds what only a composition can: that the controls and the dialogs reach the screen.
 */
@RunWith(AndroidJUnit4::class)
class SpacesHomeScreenTest : SpacesHomeFixture() {
  /** VS Code's rule for its built-in profile: the name is locked, so there is nothing to press. */
  @Test
  fun baseHasNoRenameControlAndAUserSpaceHasOne() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithContentDescription("Rename ${BASE_SPACE.name}", substring = true)
      .assertCountEquals(0)
    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").assertIsDisplayed()
  }

  @Test
  fun aSpaceCreatedByNameIsListed() {
    show(FakeSpaceRepository())

    compose.onNodeWithContentDescription(NEW_SPACE).performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput(THESIS)
    compose.onNodeWithText("Create").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("space-1 · ", substring = true).assertIsDisplayed()
  }

  /** Blank after trimming is the one name refused; a duplicate is allowed, the id tells them apart. */
  @Test
  fun aBlankNameCannotBeCreated() {
    show(FakeSpaceRepository())

    compose.onNodeWithContentDescription(NEW_SPACE).performClick()
    compose.onNodeWithText("Create").assertIsNotEnabled()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput("   ")

    compose.onNodeWithText("Create").assertIsNotEnabled()
  }

  @Test
  fun aRenamedSpaceShowsItsNewName() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextReplacement("Dissertation")
    compose.onNodeWithText("Rename").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Dissertation").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onAllNodesWithText(THESIS).assertCountEquals(0)
  }

  /** The port refuses to delete base; the screen does not offer it, as VS Code does not. */
  @Test
  fun baseHasNoDeleteControlAndAUserSpaceHasOne() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithContentDescription("Delete ${BASE_SPACE.name}", substring = true)
      .assertCountEquals(0)
    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").assertIsDisplayed()
  }

  /** The question names the id as well, so two Spaces called Thesis cannot be confused in it. */
  @Test
  fun cancellingADeleteKeepsTheSpace() {
    val repository = FakeSpaceRepository(listOf(base, thesis))
    show(repository)

    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").performClick()
    compose.onNodeWithText("Are you sure you want to permanently delete: $THESIS (space-1)?").assertIsDisplayed()
    compose.onNodeWithText("Cancel").performClick()

    compose.onNodeWithText(THESIS).assertIsDisplayed()
    assertEquals(listOf(BASE_SPACE.id, "space-1"), runBlocking { repository.spaces() }.map { it.id })
  }

  @Test
  fun aConfirmedDeleteShowsProgressThenRemovesTheRow() {
    val gated = GatedSpaceRepository(FakeSpaceRepository(listOf(base, thesis)))
    show(gated)

    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").performClick()
    confirmDelete()

    compose.onNodeWithContentDescription(SPACES_BUSY).assertIsDisplayed()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isEmpty() }
    compose.onNodeWithText(BASE_SPACE.name).assertIsDisplayed()
  }
}
