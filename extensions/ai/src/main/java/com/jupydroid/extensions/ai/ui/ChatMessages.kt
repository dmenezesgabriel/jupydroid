package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.MarkdownRenderer
import com.jupydroid.extension.api.NotebookCells
import com.jupydroid.extensions.ai.domain.ChatMessage
import com.jupydroid.extensions.ai.domain.ChatReading
import com.jupydroid.extensions.ai.domain.ChatTranscript
import com.jupydroid.extensions.ai.domain.PermissionOption
import com.jupydroid.extensions.ai.domain.ToolCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first

/** What the chat shows above its queue and field, as [reading] has it: its messages, or why there are none. */
@Composable
internal fun ColumnScope.ChatBody(
  reading: ChatReading,
  markdown: MarkdownRenderer,
  notebookCells: NotebookCells,
  choose: suspend (ToolCall, PermissionOption) -> Boolean,
  onOpenSpaceSettings: () -> Unit,
) {
  when (reading) {
    ChatReading.Opening -> Spacer(Modifier.weight(1f))
    is ChatReading.Failed -> Text(
      reading.message,
      color = MaterialTheme.colorScheme.error,
      modifier = Modifier.weight(1f),
    )
    is ChatReading.Open -> Messages(reading.transcript, markdown, notebookCells, choose, onOpenSpaceSettings)
    is ChatReading.Reconnecting -> {
      Messages(reading.transcript, markdown, notebookCells, choose, onOpenSpaceSettings)
      Text(
        "Reconnecting: ${reading.reason}",
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("chat-reconnecting"),
      )
    }
  }
}

@Composable
private fun ColumnScope.Messages(
  transcript: ChatTranscript,
  markdown: MarkdownRenderer,
  notebookCells: NotebookCells,
  onChoose: suspend (ToolCall, PermissionOption) -> Boolean,
  onOpenSpaceSettings: () -> Unit,
) {
  if (transcript.awaitsHarnessInstallation) {
    NoHarnessEmptyState(onOpenSpaceSettings, Modifier.weight(1f))
    return
  }
  val shown = transcript.messagesShown
  val names = transcript.namesAbove
  val list = rememberLazyListState()
  FollowTheNewest(list, shown)
  LazyColumn(
    state = list,
    modifier = Modifier.weight(1f).chatMessages(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    itemsIndexed(shown, key = { _, message -> message.id }) { index, message ->
      MessageItem(message, names[index], markdown, notebookCells, onChoose)
    }
  }
}

/** One message: who wrote it, when the transcript names a sender, over the row itself. */
@Composable
private fun MessageItem(
  message: ChatMessage,
  sender: String?,
  markdown: MarkdownRenderer,
  notebookCells: NotebookCells,
  onChoose: suspend (ToolCall, PermissionOption) -> Boolean,
) {
  Column {
    sender?.let { SenderName(it) }
    MessageRow(message, markdown, notebookCells, onChoose)
  }
}

/**
 * Keeps the newest message's last line in view as it arrives and as an agent streams more of it,
 * until the reader scrolls away from the end, and again once they scroll back. That is jupyter-chat's
 * rule: it opens at the end and follows only while the reader is there
 * (jupyter-chat@9e02bb70 `packages/jupyter-chat/src/components/messages/messages.tsx`).
 */
@Composable
private fun FollowTheNewest(list: LazyListState, shown: List<ChatMessage>) {
  var following by remember(list) { mutableStateOf(true) }
  LaunchedEffect(list) {
    // Judged once the reader's drag ends and its fling settles, and at no other move. On SM-X216B the
    // keyboard coming up moved the list back an item with no one scrolling it, and judged then, the
    // panel stopped following and the answer streamed out of sight
    // (ChatFollowingTest.aMoveNoDragMadeDoesNotEndTheFollowing).
    val ended = list.dragEnds
    ended.collectLatest {
      // A frame first, so a fling the drag ends in has begun before its end is awaited.
      awaitSettled(list)
      following = !list.canScrollForward
    }
  }
  val newest = shown.lastOrNull()
  // Keyed by the whole message, not its id and length: a message of tool calls keeps both while a
  // call comes to ask and its row grows by the options.
  LaunchedEffect(newest) {
    if (following) list.scrollToTheEnd(shown)
  }
  val current by rememberUpdatedState(shown)
  LaunchedEffect(list) {
    // The queue box and the keyboard take their height from the list with no message changing, and a
    // list that kept its top left its newest line under them: on SM-X216B, a call's Allow? under the
    // box (ChatQueuedQuestionsTest.theNewestLineStaysInViewWhenTheQueueAppears).
    snapshotFlow { list.viewportHeight }.collect { followTo(current, list, following) }
  }
}

/** The list's own bounds: the pane's width, named so the flow can be found by it. */
private fun Modifier.chatMessages(): Modifier = fillMaxWidth().testTag("chat-messages")

/** The list's own height, which is the room its newest line has. */
private val LazyListState.viewportHeight: Int
  get() {
    val viewport = layoutInfo.viewportSize
    return viewport.height
  }

/** The list's interactions that end a drag: the reader's finger lifting, or the fling it began. */
private val LazyListState.dragEnds: Flow<Interaction>
  get() {
    val interactions = interactionSource.interactions
    return interactions.filter { it is DragInteraction.Stop || it is DragInteraction.Cancel }
  }

/** Waits for the drag or fling [list] is in to settle: a frame, then the list's own scroll end. */
private suspend fun awaitSettled(list: LazyListState) {
  withFrameNanos {}
  snapshotFlow { list.isScrollInProgress }.first { !it }
}

/** Scrolls [shown]'s newest line back into view when only the list's room changed. */
private suspend fun followTo(shown: List<ChatMessage>, list: LazyListState, following: Boolean) {
  if (following) list.scrollToTheEnd(shown)
}

/** [shown]'s newest message scrolled to its last line, if there is one. */
private suspend fun LazyListState.scrollToTheEnd(shown: List<ChatMessage>) {
  // An offset past the item's end is clamped to the list's end, which is the item's last line.
  if (shown.isNotEmpty()) scrollToItem(shown.lastIndex, Int.MAX_VALUE)
}

/**
 * Which agent wrote the message beneath: jupyter-chat's header, the name at weight 700 in the first font
 * colour (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/messages/header.tsx`).
 */
@Composable
private fun SenderName(name: String) {
  Text(
    name,
    style = MaterialTheme.typography.labelLarge,
    fontWeight = FontWeight.Bold,
    color = MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.padding(bottom = 4.dp).testTag("chat-sender"),
  )
}

/**
 * Your question tinted, so it reads apart from the answer beneath it. A message of tool calls has no
 * text of its own and is drawn as its calls' rows, with no bubble.
 *
 * An agent's answer is drawn as markdown by [markdown], as jupyter-chat draws a message through the
 * host's rendermime (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/messages/message-renderer.tsx`).
 * Under each of its code blocks are [CodeBlockActions], as jupyter-chat puts its toolbar after each `<pre>`.
 * Your question is drawn as typed: what is typed in the field is what is read back.
 */
@Composable
private fun MessageRow(
  message: ChatMessage,
  markdown: MarkdownRenderer,
  notebookCells: NotebookCells,
  onChoose: suspend (ToolCall, PermissionOption) -> Boolean,
) {
  val calls = message.toolCalls
  if (calls.isNotEmpty()) return ToolCallRows(calls, onChoose)
  val scheme = MaterialTheme.colorScheme
  val mine = scheme.secondaryContainer
  Surface(
    color = mine.takeIf { message.fromMe } ?: scheme.surface,
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier.fillMaxWidth(),
  ) {
    when (message.fromMe) {
      true -> Text(message.body, modifier = Modifier.padding(8.dp))
      false -> MarkdownAnswer(message.body, markdown, notebookCells)
    }
  }
}

/** The agent's answer drawn as markdown, its code blocks carrying the actions beneath them. */
@Composable
private fun MarkdownAnswer(body: String, markdown: MarkdownRenderer, notebookCells: NotebookCells) {
  markdown.Draw(body, Modifier.padding(8.dp)) { code -> CodeBlockActions(code, notebookCells) }
}
