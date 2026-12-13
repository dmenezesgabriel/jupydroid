package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.domain.model.BASE_SPACE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Running and entering a Space: Run and Stop flip the row's own state, Open follows
 * it, and Settings is enabled exactly while the row is stopped.
 */
@RunWith(AndroidJUnit4::class)
class SpaceRunStopTest : SpacesHomeFixture() {
  /** A Space is entered only running, so each row's Open follows its own Running and no other's. */
  @Test
  fun openIsEnabledExactlyWhileTheRowIsRunning() {
    show(FakeSpaceRepository(listOf(base, thesis)))
    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
    compose.onNodeWithContentDescription(openThesis).assertIsNotEnabled()

    compose.onNodeWithContentDescription("Run $THESIS (space-1)").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(RUNNING).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(openThesis).assertIsEnabled()
    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
  }

  @Test
  fun openingARunningSpaceEntersItById() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run("space-1") }
    val opened = mutableListOf<String>()
    show(FakeSpaceRepository(listOf(base, thesis)), servers, onOpen = { opened += it })

    compose.onNodeWithContentDescription(openThesis).performClick()

    compose.runOnIdle { assertEquals(listOf("space-1"), opened) }
  }

  /** Entering a Space mid-act would leave the act's result unseen, so Open is held with the rest. */
  @Test
  fun openIsHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    val model = show(gated, servers)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(openBase).assertIsEnabled()
  }

  @Test
  fun runFlipsTheRowToRunningAndOffersStop() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onNodeWithContentDescription(runBase).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(RUNNING).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(stopBase).assertIsDisplayed()
    compose.onNodeWithContentDescription("Run $THESIS (space-1)").assertIsDisplayed()
  }

  @Test
  fun stopFlipsTheRowBackToStopped() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    show(FakeSpaceRepository(), servers)

    compose.onNodeWithContentDescription(stopBase).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(STOPPED).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(runBase).assertIsDisplayed()
  }

  /**
   * Settings is the mirror of Open: offered only while the row is stopped, base included, since
   * nothing is applied to a running process.
   */
  @Test
  fun settingsIsEnabledExactlyWhileTheRowIsStopped() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    show(FakeSpaceRepository(listOf(base, thesis)), servers)

    compose.onNodeWithContentDescription(settingsBase).assertIsNotEnabled()
    compose.onNodeWithContentDescription(settingsThesis).assertIsEnabled()
  }
}
