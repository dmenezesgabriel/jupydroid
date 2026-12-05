package com.jupydroid.extensions.ai

import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.ChatOpening
import com.jupydroid.extensions.ai.domain.ChatTranscript
import com.jupydroid.extensions.ai.domain.ScriptedAgentChat
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The one environment the chat tests collect a transcript in: a reading reaches the test as it is
 * sent, and opening a chat hands both the chat and its readings to the check (ADR-0188).
 */
class TranscriptCollectionTest {
  @Test
  fun collectEachDeliversEveryReadingTheFlowEmits() = runBlocking {
    val first = ChatTranscript()
    val second = ChatTranscript()
    val received = mutableListOf<ChatTranscript>()

    collectEach(flowOf(first, second)) { received += it }.join()

    assertEquals(listOf(first, second), received)
  }

  @Test
  fun collectWhileOpenHandsTheChatAndItsReadingsToTheCheckAndThenStopsCollecting() = runBlocking {
    val first = ChatTranscript().with(ChatMessage("q", "hello?", fromMe = true))
    val chat = ScriptedAgentChat(ChatOpening(listOf(first)))
    var seen: ChatTranscript? = null

    collectWhileOpen(chat) { handing, readings ->
      seen = readings.receive()
      assertEquals(chat, handing)
    }

    assertEquals(first, seen)
    assertEquals(1, chat.opened)
  }
}
