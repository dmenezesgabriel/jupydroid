package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.RecordingNotebookCells
import com.jupydroid.app.RecordingSpaceHarnessInstallerOpener
import com.jupydroid.app.RecordingWorkspaceFileOpener
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.extension.api.SidePanelContribution
import com.jupydroid.extension.api.SidePanelHost
import com.jupydroid.extensions.ai.AiExtension
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.data.fake.FakeChatFiles
import com.jupydroid.extensions.ai.data.fake.FakeQueuedQuestionsStore
import com.jupydroid.extensions.ai.domain.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The open chat of a Space that lists no ACP harness: it says why the composer is disabled and
 * offers the one button that leaves for that Space's harness installer, with a finger-wide target
 * and its visible label as the accessible name.
 *
 * Whether the pointer really lands on Settings at Harnesses is `ChatNoHarnessNavigationTest`'s.
 */
@RunWith(AndroidJUnit4::class)
class ChatNoHarnessTest {
  @get:Rule val compose = createComposeRule()

  private val installer = RecordingSpaceHarnessInstallerOpener()

  @Test
  fun anEmptyChatWithNoHarnessSaysWhyAndOffersTheSettingsButton() {
    show(answering = FakeAgentChat(personas = emptyList()))

    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode(NO_HARNESS_TITLE) }
    assertShown(NO_HARNESS_TITLE)
    assertShown(NO_HARNESS_EXPLANATION, substring = true)
    assertShown(OPEN_SPACE_SETTINGS)
    val button = compose.onNodeWithTag(NO_HARNESS_SETTINGS_TAG)
    val actionable = button.assertHasClickAction()
    actionable.assert(hasText(OPEN_SPACE_SETTINGS))
    val semantics = button.fetchSemanticsNode()
    val pressable = semantics.touchBoundsInRoot
    val heightPixels = pressable.height
    with(compose.density) { assertTrue("${heightPixels.toDp()}", heightPixels.toDp() >= 48.dp) }
  }

  @Test
  fun theButtonHandsTheHarnessInstallerRequestToTheHostOnce() {
    show(answering = FakeAgentChat(personas = emptyList()))
    compose.waitUntil(TIMEOUT_MILLIS) { hasTagNode(NO_HARNESS_SETTINGS_TAG) }

    val button = compose.onNodeWithTag(NO_HARNESS_SETTINGS_TAG)
    button.performClick()

    assertEquals(1, installer.opens)
  }

  @Test
  fun aSpaceListingAHarnessDrawsNoNoHarnessState() {
    show(answering = FakeAgentChat())

    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode("Ask the agent") }
    assertAbsentByTag(NO_HARNESS_TAG)
    assertAbsentByText(OPEN_SPACE_SETTINGS)
  }

  /** An older chat keeps its messages even when the Space now lists no harness. */
  @Test
  fun aChatWithMessagesKeepsShowingThemWithNoHarness() {
    val history = listOf(ChatMessage(id = "m", body = "an earlier question", fromMe = true))
    show(answering = FakeAgentChat(history = history, personas = emptyList()))

    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode("an earlier question") }
    assertShown("an earlier question")
    assertAbsentByTag(NO_HARNESS_TAG)
  }

  private fun show(answering: FakeAgentChat) {
    val extension = AiExtension(
      chatFor = { _, _, _ -> answering },
      chatFilesFor = { FakeChatFiles(listOf(CHAT_NAME)) },
      queuesFor = { FakeQueuedQuestionsStore() },
    )
    val panels = extension.sidePanels
    val panel: SidePanelContribution = panels.single()
    val host = SidePanelHost(
      browsedDirectory = "",
      server = null,
      spaceId = "space-1",
      RichTextMarkdownRenderer,
      RecordingNotebookCells(available = false),
      RecordingWorkspaceFileOpener(),
      installer,
    )
    compose.setThemedContent { ContributedSidePanel(panel, host) }
    tapText("untitled")
  }

  private fun hasTextNode(text: String): Boolean {
    val nodes = compose.onAllNodesWithText(text)
    val listed = nodes.fetchSemanticsNodes()
    return listed.isNotEmpty()
  }

  private fun hasTagNode(tag: String): Boolean {
    val nodes = compose.onAllNodesWithTag(tag)
    val listed = nodes.fetchSemanticsNodes()
    return listed.isNotEmpty()
  }

  private fun assertShown(text: String, substring: Boolean = false) {
    val node = compose.onNodeWithText(text, substring = substring)
    node.assertIsDisplayed()
  }

  private fun assertAbsentByTag(tag: String) {
    val node = compose.onNodeWithTag(tag)
    node.assertDoesNotExist()
  }

  private fun assertAbsentByText(text: String) {
    val node = compose.onNodeWithText(text)
    node.assertDoesNotExist()
  }

  private fun tapText(text: String) {
    val node = compose.onNodeWithText(text)
    node.performClick()
  }

  private companion object {
    const val CHAT_NAME = "untitled.chat"
    const val TIMEOUT_MILLIS = 5_000L
    const val NO_HARNESS_TITLE = "No chat harness installed"
    const val NO_HARNESS_EXPLANATION = "This Space has no ACP harness"
    const val NO_HARNESS_SETTINGS_TAG = "chat-no-harness-settings"
    const val NO_HARNESS_TAG = "chat-no-harness"
    const val OPEN_SPACE_SETTINGS = "Open Space Settings"
  }
}
