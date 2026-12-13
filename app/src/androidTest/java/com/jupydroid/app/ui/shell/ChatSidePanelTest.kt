package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.espresso.Espresso.closeSoftKeyboard
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.domain.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The AI extension's Chat panel as the shell draws it (ADR-0104): the agent's answer beneath the
 * question, read as markdown and copied from a code block's own toolbar.
 *
 * The extension itself over its fake chat: what is in question is that the panel's controls are
 * there to press, which no JVM test can answer. The composer's keys are `ChatComposerTest`'s, a
 * turn's tool calls `ChatToolCallsTest`'s.
 */
@RunWith(AndroidJUnit4::class)
class ChatSidePanelTest : ChatPanelFixture() {
  @Test
  fun theHostTitlesThePanelChat() {
    show()

    compose.onNodeWithText("Chat").assertIsDisplayed()
  }

  @Test
  fun aQuestionSentAppearsWithTheAgentsAnswerBeneathIt() {
    show()

    compose.onNodeWithTag("chat-input").performTextInput("What is a Space?")
    compose.onNodeWithTag("chat-send").performClick()

    // The keyboard left up takes most of a phone-sized window, and the panel follows the newest line,
    // so what fits in the rest depends on when it is read. A reader sees the exchange with it down.
    closeSoftKeyboard()

    compose.onNodeWithText("What is a Space?").assertIsDisplayed()
    compose.onNodeWithText("A Linux userland the app runs.").assertIsDisplayed()
  }

  /**
   * The answer goes through the renderer a markdown cell is drawn with, as jupyter-chat renders a
   * message through the host's own rendermime (jupyter-chat@2c224bc
   * `packages/jupyter-chat/src/components/messages/message-renderer.tsx`): its marks are drawn, not shown.
   */
  @Test
  fun anAnswerIsDrawnAsMarkdown() {
    show(FakeAgentChat(history = listOf(ChatMessage(id = "md", body = MARKDOWN_ANSWER, fromMe = false))))

    compose.onNodeWithText("Result").assertIsDisplayed()
    compose.onNodeWithText("one").assertIsDisplayed()
    compose.onNodeWithText("x = 1").assertIsDisplayed()
    compose.onAllNodesWithText("##", substring = true).assertCountEquals(0)
    compose.onAllNodesWithText("```", substring = true).assertCountEquals(0)
  }

  /**
   * jupyter-chat puts its toolbar after every `<pre>` of a message, right-aligned, and its Copy writes
   * the block's text (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/code-blocks/code-toolbar.tsx`).
   */
  @Test
  fun copyUnderACodeBlockPutsItsCodeOnTheClipboard() {
    val clipboard = showOnAClipboard(answered(MARKDOWN_ANSWER))

    compose.onNodeWithContentDescription("Copy").performClick()
    compose.waitForIdle()

    assertEquals("x = 1", clipboard.text())
  }

  @Test
  fun copySitsBeneathItsCodeBlockAtItsRight() {
    showOnAClipboard(answered(MARKDOWN_ANSWER))

    val code = compose.onNodeWithText("x = 1").getBoundsInRoot()
    val copy = compose.onNodeWithContentDescription("Copy").getBoundsInRoot()
    assertTrue("Copy at $copy is not beneath the code at $code", copy.top >= code.bottom)
    assertTrue("Copy at $copy is not at the code's right, $code", copy.left > (code.left + code.right) / 2)
  }

  /** "Copied!" for a second in jupyter-chat (`copy-button.tsx`); a tablet before API 33 shows no confirmation. */
  @Test
  fun copyReadsCopiedForASecond() {
    showOnAClipboard(answered(MARKDOWN_ANSWER))
    // The answer is read in on the clock; the clock stops once it is drawn.
    compose.onNodeWithContentDescription("Copy").assertIsDisplayed()
    compose.mainClock.autoAdvance = false

    compose.onNodeWithContentDescription("Copy").performClick()
    compose.mainClock.advanceTimeByFrame()
    compose.onNodeWithContentDescription("Copied").assertIsDisplayed()
    compose.mainClock.advanceTimeBy(COPIED_FOR_MILLIS)

    compose.onNodeWithContentDescription("Copy").assertIsDisplayed()
  }

  @Test
  fun anAnswerWithNoCodeBlockOffersNoCopy() {
    showOnAClipboard(answered("## Result\n\n- one"))

    compose.onNodeWithText("Result").assertIsDisplayed()
    compose.onAllNodesWithContentDescription("Copy").assertCountEquals(0)
  }

  /** The question is drawn as typed, so a fence in it is text and no code block. */
  @Test
  fun aQuestionHoldingAFenceOffersNoCopy() {
    showOnAClipboard(FakeAgentChat(history = listOf(ChatMessage(id = "q", body = MARKDOWN_ANSWER, fromMe = true))))

    compose.onNodeWithText(MARKDOWN_ANSWER).assertIsDisplayed()
    compose.onAllNodesWithContentDescription("Copy").assertCountEquals(0)
  }
}
