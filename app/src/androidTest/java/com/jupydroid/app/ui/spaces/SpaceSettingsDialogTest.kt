package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.domain.model.MAX_IDLE_SHUTDOWN_MINUTES
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.ui.environments.registerLabel
import com.jupydroid.app.ui.environments.registeredLabel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Settings dialog: the stored idle shutdown it saves, the environments the
 * Space's disk holds, and the values the port would refuse.
 */
@RunWith(AndroidJUnit4::class)
class SpaceSettingsDialogTest : SpacesHomeFixture() {
  @Test
  fun theSettingsDialogShowsTheStoredIdleShutdownAndSavesTheNewOne() {
    val repository = FakeSpaceRepository(listOf(base, thesis.copy(settings = SpaceSettings(idleShutdownMinutes = 7))))
    show(repository)

    compose.onNodeWithContentDescription(settingsThesis).performClick()
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).assertTextContains("7")
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement("2")
    compose.onNodeWithText(SAVE_SETTINGS).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repository.spaces().last().settings.idleShutdownMinutes == 2 }
    }
  }

  /** Opening Settings reads that Space's own environments, so the dialog lists what is on its disk. */
  @Test
  fun theSettingsDialogListsTheSpacesEnvironments() {
    val environments = FakeSpaceEnvironments(mapOf("space-1" to listOf(PythonEnvironment("envs/stats", true))))
    show(FakeSpaceRepository(listOf(base, thesis)), environments = environments)

    compose.onNodeWithContentDescription(settingsThesis).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText("envs/stats").fetchSemanticsNodes().isNotEmpty() }
  }

  /** Register acts from inside Settings, and the dialog shows the environment as the disk now has it. */
  @Test
  fun registerInSettingsShowsTheEnvironmentRegistered() {
    val environments = FakeSpaceEnvironments(mapOf("space-1" to listOf(PythonEnvironment("envs/stats", true))))
    show(FakeSpaceRepository(listOf(base, thesis)), environments = environments)
    compose.onNodeWithContentDescription(settingsThesis).performClick()
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(registerLabel("envs/stats")).fetchSemanticsNodes().isNotEmpty()
    }

    // Below the dialog's fold since the Default kernel field: a click on an unscrolled node lands nowhere.
    compose.onNodeWithContentDescription(registerLabel("envs/stats")).performScrollTo().performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(registeredLabel("stats")).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** What the port would refuse cannot be saved: past a day, below zero, or not a number at all. */
  @Test
  fun anIdleShutdownOutsideTheRangeCannotBeSaved() {
    show(FakeSpaceRepository(listOf(base, thesis)))
    compose.onNodeWithContentDescription(settingsThesis).performClick()

    listOf("${MAX_IDLE_SHUTDOWN_MINUTES + 1}", "-1", "", "two").forEach { typed ->
      compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement(typed)
      compose.onNodeWithText(SAVE_SETTINGS).assertIsNotEnabled()
    }
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement("0")
    compose.onNodeWithText(SAVE_SETTINGS).assertIsEnabled()
  }
}
