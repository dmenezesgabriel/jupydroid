package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.ChatTranscript
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Following the conversation: an answer scrolls to its last line until the reader
 * scrolls away, and a reopened chat opens at its newest line. `ChatMessages.kt` reads
 * a drag that was not made as an attempt to follow.
 */
@RunWith(AndroidJUnit4::class)
class ChatFollowingTest : ChatPanelFixture() {
  @Test
  fun aLongAnswerIsFollowedToItsLastLine() {
    show(FakeAgentChat(replies = mapOf("Count" to LONG_ANSWER)))

    compose.onNodeWithTag("chat-input").performTextInput("Count")
    compose.onNodeWithTag("chat-send").performClick()

    compose.waitForIdle()
    assertEquals(scrollRange().maxValue(), scrollRange().value())
  }

  @Test
  fun aChatReadBackOpensAtItsNewestLine() {
    show(FakeAgentChat(history = listOf(ChatMessage(id = "old", body = LONG_ANSWER, fromMe = false))))

    compose.waitForIdle()
    assertEquals(scrollRange().maxValue(), scrollRange().value())
  }

  /**
   * A call's message keeps its id and its empty body while its calls change, so a call that comes to
   * ask grows its row with nothing else to follow it by: on the tablet its options once sat below the
   * field, out of reach.
   */
  @Test
  fun aCallThatComesToAskIsFollowedToItsOptions() {
    val old = ChatMessage(id = "old", body = LONG_ANSWER, fromMe = false)
    val running = awaiting().copy(permission = null)
    val chat = SettableAgentChat(ChatTranscript(listOf(old, callsMessage(running))))
    show(chat)
    compose.waitForIdle()

    chat.shown.value = ChatTranscript(listOf(old, callsMessage(awaiting())))

    compose.waitForIdle()
    assertEquals(scrollRange().maxValue(), scrollRange().value())
  }

  /**
   * Only the reader's finger leaves the end. On SM-X216B the keyboard coming up for a fourth question
   * moved the list back an item with no drag, and the answer then streamed out of sight. Under
   * edge-to-edge a test host cannot make that layout move, so a scroll to the top that no finger made
   * stands in for it.
   */
  @Test
  fun aMoveNoDragMadeDoesNotEndTheFollowing() {
    val history = listOf(ChatMessage(id = "old", body = LONG_ANSWER, fromMe = false))
    show(FakeAgentChat(history = history, replies = mapOf("Again" to LONG_ANSWER)))
    compose.onNodeWithTag("chat-messages").performScrollToIndex(0)

    compose.onNodeWithTag("chat-input").performTextInput("Again")
    compose.onNodeWithTag("chat-send").performClick()

    compose.waitForIdle()
    assertEquals(scrollRange().maxValue(), scrollRange().value())
  }

  /** jupyter-chat stops following once the reader scrolls away from the end (`messages.tsx`). */
  @Test
  fun aReaderScrolledUpIsLeftWhereTheyAre() {
    val history = listOf(ChatMessage(id = "old", body = LONG_ANSWER, fromMe = false))
    show(FakeAgentChat(history = history, replies = mapOf("Again" to LONG_ANSWER)))
    compose.onNodeWithTag("chat-messages").performTouchInput { swipeDown() }
    compose.waitForIdle()
    val readerLeftItAt = scrollRange().value()

    compose.onNodeWithTag("chat-input").performTextInput("Again")
    compose.onNodeWithTag("chat-send").performClick()

    compose.waitForIdle()
    assertEquals(readerLeftItAt, scrollRange().value())
  }
}
