package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.width
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.ui.shell.UntitledChatPanel.Companion.TIMEOUT_MILLIS
import com.jupydroid.app.ui.textLayout
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.ChatTranscript
import com.jupydroid.extensions.ai.domain.ToolCall
import com.jupydroid.extensions.ai.domain.ToolCallPermission
import com.jupydroid.extensions.ai.domain.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A turn's tool calls and their permissions: one row per call, the agent's options
 * readable and taken, and Stop offered only while the agent writes.
 */
@RunWith(AndroidJUnit4::class)
class ChatToolCallsTest : ChatPanelFixture() {
  /**
   * A message that holds only an agent's tool calls has no text, and is drawn as one row per call, each
   * with its mark and title, between the question and the answer around it.
   */
  @Test
  fun eachToolCallIsARowWithItsMarkAndTitle() {
    val read = ToolCall(id = "c1", title = "probe.txt", status = ToolCallStatus.Completed)
    val run = ToolCall(id = "c2", title = "echo probe", status = ToolCallStatus.Failed)
    val calls = ChatMessage(id = "t", body = "", fromMe = false, toolCalls = listOf(read, run))
    show(FakeAgentChat(history = listOf(ChatMessage(id = "q", body = "read it", fromMe = true), calls)))

    compose.onNodeWithText("probe.txt").assertIsDisplayed()
    compose.onNodeWithText("\u2713").assertIsDisplayed()
    compose.onNodeWithText("echo probe").assertIsDisplayed()
    compose.onNodeWithText("\u2717").assertIsDisplayed()
    val firstRow = compose.onAllNodesWithTag("chat-tool-call")[0].fetchSemanticsNode().boundsInRoot
    assertTrue(firstRow.top >= compose.onNodeWithText("read it").fetchSemanticsNode().boundsInRoot.bottom)
  }

  /**
   * A call awaiting the user offers the agent's own options under "Allow?", and pressing one answers
   * it: the row then names the option chosen, as jupyter-chat-components@992c6fb draws it
   * (`src/components/grouped-tool-calls.tsx`, `PermissionButtons`, `PermissionLabel`).
   */
  @Test
  fun aCallAwaitingApprovalOffersTheAgentsOptionsAndTakesOne() {
    show(FakeAgentChat(history = listOf(callsMessage(awaiting()))))

    compose.onNodeWithText("Allow?", substring = true).assertIsDisplayed()
    listOf("Always allow", "Reject").forEach { compose.onNodeWithText(it).assertIsDisplayed() }
    compose.onNodeWithText("Allow once").performClick()

    compose.onNodeWithText("Allow?", substring = true).assertDoesNotExist()
    compose.onNodeWithText("- Allow once").assertIsDisplayed()
  }

  /**
   * A waiting call's options stay readable and pressable however long the command it asks to run: the
   * command wraps within its block, and each of opencode's three choices keeps its label on one line
   * and its face a finger wide at the side panel's width. A row the command fills to its end leaves
   * each choice as wide as one character, its label drawn one letter per line down the bubble's edge -
   * what a `bash` request for a long `ps aux … | head` drew in a Space's chat on `SM-X216B`.
   */
  @Test
  fun aWaitingCallsOptionsStayOnOneLineAtThePanelsWidth() {
    val panel = UntitledChatPanel(compose, width = SIDE_PANE)
    panel.show(FakeAgentChat(history = listOf(callsMessage(awaiting(LONG_COMMAND)))))

    assertEveryChoiceIsReadable()
  }

  /** The same request in a `.chat` tab, whose pane is wider than the command's own line: still readable. */
  @Test
  fun aWaitingCallsOptionsStayOnOneLineInATab() {
    val panel = UntitledChatPanel(compose, width = TAB_PANE)
    panel.show(FakeAgentChat(history = listOf(callsMessage(awaiting(LONG_COMMAND)))))

    assertEveryChoiceIsReadable()
  }

  /** The option taken is named where it can be read: one line under the long command, not one letter per line. */
  @Test
  fun aChosenOptionIsNamedOnOneLineUnderALongCommand() {
    val panel = UntitledChatPanel(compose, width = SIDE_PANE)
    panel.show(FakeAgentChat(history = listOf(callsMessage(awaiting(LONG_COMMAND).chosenBy(ALWAYS_ALLOW)))))

    val named = compose.onNodeWithText("- Always allow")
    val drawn = named.textLayout()
    assertEquals("'- Always allow' is drawn on ${drawn.lineCount} lines", 1, drawn.lineCount)
  }

  /** jupyter-chat enables Stop only while a bot writes (jupyter-chat@2c224bc `stop-button.tsx`). */
  @Test
  fun stopIsNotOfferedWhileNoAgentWrites() {
    show()

    compose.onNodeWithTag("chat-stop").assertDoesNotExist()
  }

  /** Stop sits left of Send, at 90 to Send's 100 in jupyter-chat's registration (`toolbar-registry.tsx`). */
  @Test
  fun stopBesideSendStopsTheReplyAndGoesAway() {
    show(FakeAgentChat(writing = true))

    val stop = panel.bounds("chat-stop")
    val send = panel.bounds("chat-send")
    assertTrue("Stop $stop is not left of Send $send", stop.right <= send.left)
    assertEquals(send.center.y, stop.center.y, 1f)
    compose.onNodeWithTag("chat-stop").performClick()

    compose.onNodeWithTag("chat-stop").assertDoesNotExist()
  }

  /** A rejected call is a cross, whatever the agent then says of its status (`ToolCallRow`'s `isRejected`). */
  @Test
  fun aRejectedCallIsACrossBesideTheOptionChosen() {
    val rejected = awaiting().copy(status = ToolCallStatus.Completed, permission = ToolCallPermission.Resolved(REJECT))
    show(FakeAgentChat(history = listOf(callsMessage(rejected))))

    compose.onNodeWithText("\u2717").assertIsDisplayed()
    compose.onNodeWithText("- Reject").assertIsDisplayed()
  }

  /** A chat whose server stopped says so while it opens again, and is read back from the new one. */
  @Test
  fun aDroppedChatSaysItIsReconnectingThenReadsTheChatBack() {
    val asked = ChatTranscript(listOf(ChatMessage(id = "q", body = "before the drop", fromMe = true)))
    val chat = DroppingAgentChat(before = asked, after = asked.with(ChatMessage("a", "read back", fromMe = false)))
    show(chat)
    compose.onNodeWithTag("chat-input").performTextInput("again")

    compose.onNodeWithText("Reconnecting: ${DroppingAgentChat.DROPPED}").assertIsDisplayed()
    compose.onNodeWithText("before the drop").assertIsDisplayed()
    compose.onNodeWithTag("chat-send").assertIsNotEnabled()

    chat.reopen()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText("read back").fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithTag("chat-send").assertIsEnabled()
  }
}
