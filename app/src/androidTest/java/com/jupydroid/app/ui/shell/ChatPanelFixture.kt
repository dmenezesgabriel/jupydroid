package com.jupydroid.app.ui.shell

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.ScrollAxisRange
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.RecordingClipboard
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.app.ui.textLayout
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.domain.AgentChat
import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.PermissionOption
import com.jupydroid.extensions.ai.domain.ToolCall
import com.jupydroid.extensions.ai.domain.ToolCallPermission
import com.jupydroid.extensions.ai.domain.ToolCallStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule

/**
 * What every Chat-panel suite needs: the panel opened over a fake agent, at a side
 * pane's width and in a `.chat` tab, with the rows and calls the cases are stated on.
 *
 * A base class rather than a function file because what is shared is stateful: the
 * composition rule, the panel and the agent answering behind it.
 */
open class ChatPanelFixture {
  @get:Rule val compose = createComposeRule()

  internal val panel = UntitledChatPanel(compose)
  internal val fake = FakeAgentChat(replies = mapOf("What is a Space?" to "A Linux userland the app runs."))

  /**
   * Every choice handable to the agent under "Allow?" keeps its label on one line and its face a finger
   * wide - not the one character a command that took the row's width leaves it.
   */
  internal fun assertEveryChoiceIsReadable() {
    OPTION_LABELS.forEach { label ->
      val choice = compose.onNode(hasTestTag("chat-tool-call-option") and hasText(label) and hasClickAction())
      val drawn = choice.textLayout()
      val face = choice.getBoundsInRoot()
      assertEquals("'$label' is drawn on ${drawn.lineCount} lines", 1, drawn.lineCount)
      assertTrue("'$label' is $face wide, narrower than a finger", face.right - face.left >= FINGER)
    }
  }

  /** How far the messages are scrolled, and how far they can be - what a screen reader reads. */
  internal fun scrollRange(): ScrollAxisRange = compose.onNodeWithTag("chat-messages").fetchSemanticsNode()
    .config[SemanticsProperties.VerticalScrollAxisRange]

  internal fun awaiting(title: String = "echo probe") = ToolCall(
    id = "c1",
    title = title,
    status = ToolCallStatus.Running,
    permission = ToolCallPermission.Pending(sessionId = "s1", options = listOf(ALLOW_ONCE, ALWAYS_ALLOW, REJECT)),
  )

  /** The same call once the user answered it with [option], as the server reports it afterwards. */
  internal fun ToolCall.chosenBy(option: PermissionOption) = copy(permission = ToolCallPermission.Resolved(option))

  internal fun callsMessage(call: ToolCall) = ChatMessage(id = "t", body = "", fromMe = false, toolCalls = listOf(call))

  /** The panel at a side pane's width beside a wider one, under the window's key row as the app draws it. */
  internal fun showBesideAPane(alsoCompose: @Composable () -> Unit = {}) {
    compose.setThemedContent {
      alsoCompose()
      ChatBesideAPane()
    }
    panel.open()
  }

  /** The two-pane arrangement the chat is drawn in, under the host that lifts its key row to the window. */
  @Composable
  internal fun ChatBesideAPane() {
    WindowKeyRowHosted {
      Row(modifier = Modifier.fillMaxSize()) {
        ChatPane()
        Box(modifier = Modifier.weight(1f))
      }
    }
  }

  /** The chat's side pane, at the width a phone gives it. */
  @Composable
  internal fun ChatPane() {
    Box(modifier = Modifier.width(SIDE_PANE)) {
      ContributedSidePanel(contribution = panel.contribution(fake), host = UntitledChatPanel.HOST)
    }
  }

  internal fun show(answering: AgentChat = fake) = panel.show(answering)

  /** The panel open on [answering], copying to a clipboard the test reads back. */
  internal fun showOnAClipboard(answering: AgentChat): RecordingClipboard {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val clipboard = RecordingClipboard(context.getSystemService(ClipboardManager::class.java))
    compose.setThemedContent {
      CompositionLocalProvider(LocalClipboard provides clipboard) {
        ContributedSidePanel(panel.contribution(answering), UntitledChatPanel.HOST)
      }
    }
    panel.open()
    return clipboard
  }

  internal fun answered(body: String) =
    FakeAgentChat(history = listOf(ChatMessage(id = "a", body = body, fromMe = false)))

  /** A key on Chat's row, and not one with the same text elsewhere. */
  internal fun rowKey(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(CHAT_KEY_ROW)))

  internal companion object {
    /** Taller than any screen the tests run on, one number per line. */
    val LONG_ANSWER = (1..200).joinToString("\n")

    /** A heading, a list and a fenced block: the three things an agent's answer is most made of. */
    val MARKDOWN_ANSWER = "## Result\n\n- one\n\n```python\nx = 1\n```"

    /** How long Copy reads Copied, with a frame to spare. */
    const val COPIED_FOR_MILLIS = 1_100L

    const val CHAT_KEY_ROW = "chat_key_row"
    val SIDE_PANE = 360.dp

    /** The smallest face a finger can hit. */
    val FINGER = 48.dp

    /** A `.chat` tab's pane on the tablet, wider than the panel and narrower than the window. */
    val TAB_PANE = 900.dp

    /** A command longer than either pane's line: the `bash` request a Space's chat asked about on `SM-X216B`. */
    const val LONG_COMMAND = "ps aux 2>/dev/null | grep -i \"ipykernel\" | grep -v grep; echo \"--- logs ---\"; " +
      "find jupyter -name \"*.log\" 2>/dev/null; ls -la runtime 2>/dev/null; " +
      "echo \"--- server log tails ---\"; find / -name \"jupyter_server*.log\" 2>/dev/null | head"

    /** opencode's three, as its `bash` request was logged on the tablet. */
    val ALLOW_ONCE = PermissionOption(id = "once", name = "Allow once", rejects = false)
    val ALWAYS_ALLOW = PermissionOption(id = "always", name = "Always allow", rejects = false)
    val REJECT = PermissionOption(id = "reject", name = "Reject", rejects = true)

    /** Their labels, as the buttons read them. */
    val OPTION_LABELS = listOf(ALLOW_ONCE, ALWAYS_ALLOW, REJECT).map(PermissionOption::name)
  }
}
