package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.ui.shell.UntitledChatPanel.Companion.TIMEOUT_MILLIS
import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.ChatTranscript
import com.jupydroid.extensions.ai.domain.PermissionOption
import com.jupydroid.extensions.ai.domain.ToolCall
import com.jupydroid.extensions.ai.domain.ToolCallChoiceException
import com.jupydroid.extensions.ai.domain.ToolCallPermission
import com.jupydroid.extensions.ai.domain.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A choice the chat refuses is read as the failure it is, and costs the person neither the option they
 * pressed nor the question they queued behind it: the call is still waiting on them, so the row is
 * pressable the moment the chat reads its turn again and the queue still holds its question.
 *
 * `ToolCallRows.kt`'s `PermissionButton` is where the press is undone - it re-enables on the `false`
 * `ChatPanel.choose` returns - and no JVM test can press it.
 */
@RunWith(AndroidJUnit4::class)
class ChatRefusedChoiceTest {
  @get:Rule val compose = createComposeRule()

  private val panel = UntitledChatPanel(compose)

  @Test
  fun aRefusedChoiceReadsItsFailureAndKeepsTheQuestionQueuedBehindIt() {
    val chat = waitingOnAChoice()
    val queued = compose.onNodeWithText("1 queued")
    queued.assertIsDisplayed()

    option().performClick()

    // The chat reads the failure the refused choice raised, naming the option and the call it was for.
    val failure = compose.onNodeWithText("choosing 'Allow once' for 'echo probe' failed: the server refused")
    failure.assertIsDisplayed()
    // The question behind it is still the person's to send, and was not sent into the refused turn.
    queued.assertIsDisplayed()
    val asked = chat.asked
    assertTrue("asked $asked while the choice had failed", asked.isEmpty())
  }

  @Test
  fun aRefusedChoicesOptionIsPressableAgainAndTakingItAnswers() {
    val chat = waitingOnAChoice()
    option().performClick()
    val queued = compose.onNodeWithText("1 queued")
    queued.assertIsDisplayed()

    // The call is still waiting, so the chat reads it again: the row is back and pressable.
    chat.show(ChatTranscript(listOf(CALL), agentWriting = true))
    compose.waitUntil(TIMEOUT_MILLIS, condition = { optionIsEnabled() })
    chat.refusal = null
    option().performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { chat.chosen == listOf(ALLOW) }
    val chosen = chat.chosen
    assertEquals(ALLOW, chosen.single())
  }

  /** The panel on a chat whose one call waits for a choice, with that choice refused if taken. */
  private fun waitingOnAChoice(): SettableAgentChat {
    val chat = SettableAgentChat(ChatTranscript(listOf(CALL)))
    chat.refusal = ToolCallChoiceException(WAITING, ALLOW, "the server refused")
    panel.show(chat)
    panel.send("is it working?")
    return chat
  }

  private fun optionIsEnabled(): Boolean = runCatching { option().assertIsEnabled() }.isSuccess

  private fun option() = compose.onNode(hasText(ALLOW.name) and hasTestTag("chat-tool-call-option"))

  private companion object {
    val ALLOW = PermissionOption(id = "once", name = "Allow once", rejects = false)
    val WAITING = ToolCall("c1", "echo probe", ToolCallStatus.Running, ToolCallPermission.Pending("s1", listOf(ALLOW)))
    val CALL = ChatMessage("t", "", fromMe = false, toolCalls = listOf(WAITING))
  }
}
