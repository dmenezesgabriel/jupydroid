package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.width
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Chat's composer: the box a question is typed into, the Send inside it, and the
 * window's key row while the box holds the caret.
 */
@RunWith(AndroidJUnit4::class)
class ChatComposerTest : ChatPanelFixture() {
  @Test
  fun nothingIsSentUntilAQuestionIsWritten() {
    show()

    compose.onNodeWithTag("chat-send").assertIsNotEnabled()
  }

  /**
   * One bordered box holds the field and, in a row beneath it, Send, the way jupyter-chat draws its
   * input (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/input/chat-input.tsx`).
   */
  @Test
  fun sendSitsInsideTheInputsBoxBeneathTheField() {
    show()

    val box = panel.bounds("chat-input-box")
    val send = panel.bounds("chat-send")
    assertTrue("Send $send is not inside the input's box $box", box.intersect(send) == send)
    assertTrue(
      "Send $send is not beneath the field ${panel.bounds("chat-input")}",
      send.top >= panel.bounds("chat-input").bottom,
    )
  }

  @Test
  fun sendIsPaddedAlikeFromTheBoxsRightAndBottom() {
    show()

    val box = panel.bounds("chat-input-box")
    val send = panel.bounds("chat-send")
    assertEquals(box.right - send.right, box.bottom - send.bottom, 1f)
  }

  /** The question's keys are the window's row, as a cell's are, though Chat sits in a side panel. */
  @Test
  fun aFocusedQuestionPublishesItsKeysAcrossTheWindow() {
    showBesideAPane()

    compose.onNodeWithTag("chat-input").performClick()

    assertEquals(compose.onRoot().getBoundsInRoot().width, compose.onNodeWithTag(CHAT_KEY_ROW).getBoundsInRoot().width)
  }

  @Test
  fun theRowsKeysTypeIntoTheQuestion() {
    showBesideAPane()
    compose.onNodeWithTag("chat-input").performClick()

    val at = rowKey("@")
    at.performScrollTo()
    at.performClick()
    val slash = rowKey("/")
    slash.performScrollTo()
    slash.performClick()

    compose.onNodeWithTag("chat-input").assert(hasText("@/"))
  }

  /** A question is prose: Tab would indent nothing, and there is no kernel history to walk. */
  @Test
  fun theQuestionsRowCarriesNoTabAndNoHistoryKeys() {
    showBesideAPane()

    compose.onNodeWithTag("chat-input").performClick()

    val at = rowKey("@")
    at.performScrollTo()
    at.assertIsDisplayed()
    rowKey("Tab").assertDoesNotExist()
    rowKey("Hist ↑").assertDoesNotExist()
  }

  @Test
  fun theRowLeavesWithTheCaret() {
    lateinit var focus: FocusManager
    showBesideAPane { focus = LocalFocusManager.current }
    compose.onNodeWithTag("chat-input").performClick()
    compose.onNodeWithTag(CHAT_KEY_ROW).assertIsDisplayed()

    compose.runOnIdle { focus.clearFocus() }

    compose.onNodeWithTag(CHAT_KEY_ROW).assertDoesNotExist()
  }
}
