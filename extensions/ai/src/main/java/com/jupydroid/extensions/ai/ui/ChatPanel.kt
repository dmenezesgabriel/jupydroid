package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.FocusRingIconButton
import com.jupydroid.extension.api.KeyRowPublished
import com.jupydroid.extension.api.MarkdownRenderer
import com.jupydroid.extension.api.NotebookCells
import com.jupydroid.extension.api.focusRing
import com.jupydroid.extensions.ai.domain.AgentChat
import com.jupydroid.extensions.ai.domain.AgentChatException
import com.jupydroid.extensions.ai.domain.AgentCommand
import com.jupydroid.extensions.ai.domain.AgentPick
import com.jupydroid.extensions.ai.domain.ChatFile
import com.jupydroid.extensions.ai.domain.ChatReading
import com.jupydroid.extensions.ai.domain.ChatTranscript
import com.jupydroid.extensions.ai.domain.PermissionOption
import com.jupydroid.extensions.ai.domain.QuestionQueue
import com.jupydroid.extensions.ai.domain.QueuedQuestionsStore
import com.jupydroid.extensions.ai.domain.QueuedQuestionsStoreException
import com.jupydroid.extensions.ai.domain.ToolCall
import com.jupydroid.extensions.ai.domain.readOrNone
import com.jupydroid.extensions.ai.domain.readings
import kotlinx.coroutines.launch

/**
 * An open chat: its messages, oldest first, over a field to ask the agent in. The
 * host draws the title bar, the surface and the inset around it.
 *
 * **Open while the panel is shown**: leaving the panel drops it from the composition, which stops
 * collecting [AgentChat.transcript] and closes the socket; opening it again reads the chat back from
 * its file. jupyterlab-chat keeps a chat open while any client is, and frees it after (`chat_manager.py`).
 * A chat that drops while shown opens again on its own ([readings]), its last messages still drawn.
 *
 * ```
 * val chat = FakeAgentChat(replies = mapOf("hello?" to "hi"))
 * ChatPanel(chat, ChatFile("untitled.chat"), FakeQueuedQuestionsStore(), host.markdown, host.notebookCells,
 *   onOpenSpaceSettings = { host.harnessInstaller.open() })
 * ```
 *
 * @param file the chat's file, by which [queues] keeps the questions waiting in it, so they are there
 *   when it is opened again, as after the app was killed, and asked once no reply arrives.
 * @param onOpenSpaceSettings opens the entered Space's Settings at its Harnesses section, which the
 *   no-harness empty state offers as its one action.
 */
@Composable
fun ChatPanel(
  chat: AgentChat,
  file: ChatFile,
  queues: QueuedQuestionsStore,
  markdown: MarkdownRenderer,
  notebookCells: NotebookCells,
  onOpenSpaceSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val readingState = remember(chat) { mutableStateOf<ChatReading>(ChatReading.Opening) }
  var reading by readingState
  LaunchedEffect(chat) { chat.readings().collect { reading = it } }
  val scope = rememberCoroutineScope()
  // A refused choice is shown as a refused question is, and its row offers the options again.
  val choose: suspend (ToolCall, PermissionOption) -> Boolean = { call, option ->
    try {
      chat.choose(call, option)
      true
    } catch (failure: AgentChatException) {
      reading = ChatReading.Failed(failure.message.orEmpty())
      false
    }
  }
  // A refused question or stop, or questions that could not be kept, are shown as the chat failing,
  // with what refused it.
  val attempt: (suspend () -> Unit) -> Unit = { action ->
    scope.launch { attemptReading(action, readingState) }
  }
  // Null until what was kept for the chat is read, so nothing is asked or written over it before then.
  var queue by remember(chat) { mutableStateOf<QuestionQueue?>(null) }
  LaunchedEffect(chat) { queue = QuestionQueue(pending = queues.readOrNone(file)) }
  // The queue as [change] leaves it, from what it is when the tap lands, not when it was drawn: the
  // oldest may have been asked in between. Each write is launched in the order of the changes, and the
  // store takes them in that order.
  val keepPending: (List<String>) -> Unit = { pending -> attempt { queues.write(file, pending) } }
  val keep: ((QuestionQueue) -> QuestionQueue) -> Unit = keep@{ change ->
    val before = queue ?: return@keep
    val next = change(before)
    queue = next
    if (next.pending != before.pending) keepPending(next.pending)
  }
  // What was picked for the questions sent next, as jupyter-ai stamps it on each
  // (jupyter-ai-persona-manager@d5ed04b `src/metadata.ts`).
  var pick by remember(chat) { mutableStateOf(AgentPick()) }
  val askDue: (ChatTranscript) -> Unit = askDue@{ transcript ->
    // With no agent to ask, the queue holds: a question to no one would never be answered.
    val agent = pick.agentIn(transcript) ?: return@askDue
    val seen = queue?.seen(transcript) ?: return@askDue
    val due = seen.due(transcript)
    if (due == null) {
      queue = seen
      return@askDue
    }
    val asked = seen.asked()
    queue = asked
    // Taken off what is kept before it is asked, as VS Code dequeues a pending request before sending
    // it (`processNextPendingRequest`): a kill between the two loses it rather than asking it twice.
    attempt {
      queues.write(file, asked.pending)
      chat.ask(due, agent, pick.selection.listedIn(transcript.agentSettings))
    }
  }
  val open = (reading as? ChatReading.Open)?.transcript
  val read = queue != null
  val agent = selectedAgent(chat, open, pick, attempt)
  LaunchedEffect(open, read) { open?.let(askDue) }
  val shownQueue = queue ?: QuestionQueue()
  val editQuestion: (String) -> Unit = { question -> keep { it.editing(question) } }
  // Asked at once if the reply it was held through has already ended.
  val saveQuestion: (String, String) -> Unit = { question, into ->
    keep { it.edited(question, into) }
    open?.let(askDue)
  }
  val removeQuestion: (String) -> Unit = { question -> keep { it.removed(question) } }
  // Through the queue, so a question sent while a reply arrives does not cut it short.
  val askQuestion: (String) -> Unit = { question ->
    keep { it.sent(question) }
    open?.let(askDue)
  }
  val stopWriting: () -> Unit = { attempt { chat.stop() } }
  val chooseAgent: (AgentPick) -> Unit = { pick = it }
  Column(modifier = modifier.fillMaxSize()) {
    ChatBody(reading, markdown, notebookCells, choose, onOpenSpaceSettings)
    QueuedQuestions(
      shownQueue.pending,
      editing = shownQueue.held,
      onEdit = editQuestion,
      onSave = saveQuestion,
      onRemove = removeQuestion,
    )
    QuestionField(
      enabled = agent != null && read,
      writing = open?.agentWriting == true,
      commands = open?.agentCommands.orEmpty(),
      onAsk = askQuestion,
      onStop = stopWriting,
    ) {
      AgentControls(open ?: ChatTranscript(), pick, chooseAgent)
    }
  }
}

/**
 * Runs [action], and shows it as the chat failing when it is refused by the chat or by the queue;
 * a cancellation still goes where it was thrown.
 */
private suspend fun attemptReading(action: suspend () -> Unit, reading: MutableState<ChatReading>) {
  try {
    action()
  } catch (failure: AgentChatException) {
    reading.value = ChatReading.Failed(failure.message.orEmpty())
  } catch (failure: QueuedQuestionsStoreException) {
    reading.value = ChatReading.Failed(failure.message.orEmpty())
  }
}

/**
 * The question being written; Send clears it and hands it to [onAsk]. One bordered box, the field
 * above and Send in a row beneath it, as jupyter-chat draws its input
 * (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/input/chat-input.tsx`). While an agent
 * is [writing], Stop sits left of Send, where jupyter-chat's registration, commented out until its
 * click is done, puts it: 90 to Send's 100 (`packages/jupyter-chat/src/components/input/toolbar-registry.tsx`).
 *
 * Left in that row are the agent's [controls], where jupyter-ai's persona controls sit in it
 * (jupyter-ai-persona-manager@d5ed04b `src/persona-controls.tsx`). Above the field, the agent's
 * [commands] the question could still become ([SlashCommands]); picking one puts it in the field.
 *
 * While the field has the caret it publishes [ChatKeyRow] to the window, as a cell publishes its
 * symbol row. The question is a [TextFieldValue] rather than a `String` so a key can go in at the caret.
 */
@Composable
private fun QuestionField(
  enabled: Boolean,
  writing: Boolean,
  commands: List<AgentCommand>,
  onAsk: (String) -> Unit,
  onStop: () -> Unit,
  controls: @Composable () -> Unit,
) {
  var question by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
  var focused by remember { mutableStateOf(false) }
  if (focused) {
    PublishedKeyRow(question) { question = it }
  }
  val shape = RoundedCornerShape(8.dp)
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .border(1.dp, MaterialTheme.colorScheme.outline, shape)
      .clip(shape)
      .semantics { testTagsAsResourceId = true }
      .testTag("chat-input-box"),
  ) {
    SlashCommands(commands, question.text) { question = TextFieldValue(it.typed, TextRange(it.typed.length)) }
    QuestionText(question, onChange = { question = it }, onFocusChange = { focused = it })
    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
    // 8 dp, and the button's 48 dp touch target adds 4 dp around its 40 dp face: the face sits
    // 12 dp in, as jupyter-chat's toolbar pads its 24 px button.
    QuestionActions(
      enabled = enabled && question.text.isNotBlank(),
      writing = writing,
      onStop = onStop,
      onSend = {
        onAsk(question.text)
        question = TextFieldValue()
      },
      controls = controls,
    )
  }
}

/** The row under the field: the agent's controls, then Stop while it writes, then Send. */
@Composable
private fun QuestionActions(
  enabled: Boolean,
  writing: Boolean,
  onStop: () -> Unit,
  onSend: () -> Unit,
  controls: @Composable () -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
    Box(Modifier.weight(1f)) { controls() }
    if (writing) StopButton(onStop)
    SendButton(enabled = enabled, onClick = onSend)
  }
}

/**
 * The window's key row while the question has the caret, as a cell publishes its symbol row; a key
 * puts itself at the caret, replacing the selection.
 */
@Composable
private fun PublishedKeyRow(question: TextFieldValue, onQuestion: (TextFieldValue) -> Unit) {
  KeyRowPublished {
    ChatKeyRow(
      onType = { key -> onQuestion(question.typedFromKeyRow(key)) },
      onMoveCaret = { by -> onQuestion(question.caretMovedBy(by)) },
    )
  }
}

/** The field itself: no underline and no fill, since the box around it is the border. */
@Composable
private fun QuestionText(
  question: TextFieldValue,
  onChange: (TextFieldValue) -> Unit,
  onFocusChange: (Boolean) -> Unit,
) {
  val interactions = remember { MutableInteractionSource() }
  BasicTextField(
    value = question,
    onValueChange = onChange,
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
    maxLines = 10,
    interactionSource = interactions,
    modifier = Modifier.fillMaxWidth().onFocusChanged { onFocusChange(it.isFocused) }.testTag("chat-input"),
  ) { field ->
    TextFieldDefaults.DecorationBox(
      value = question.text,
      innerTextField = field,
      enabled = true,
      singleLine = false,
      visualTransformation = VisualTransformation.None,
      interactionSource = interactions,
      placeholder = { Text("Ask the agent") },
      contentPadding = PaddingValues(12.dp),
      container = {},
    )
  }
}

/**
 * jupyter-chat's stop is a plain icon button with MUI's `StopIcon`, titled "Stop generating"
 * (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/input/buttons/stop-button.tsx`).
 */
@Composable
private fun StopButton(onClick: () -> Unit) {
  FocusRingIconButton(onClick = onClick, modifier = Modifier.testTag("chat-stop")) {
    Icon(Icons.Filled.Stop, contentDescription = "Stop")
  }
}

/**
 * jupyter-chat's send is an up arrow on the brand fill with a 2 px radius (`send-button.tsx`,
 * `theme-provider.ts`). The fill here is `primaryContainer`, the app's button fill, as `primary` is
 * its link colour (`app/src/main/java/com/jupydroid/app/theme/Theme.kt`).
 */
@Composable
private fun SendButton(enabled: Boolean, onClick: () -> Unit) {
  FilledIconButton(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(2.dp),
    colors = IconButtonDefaults.filledIconButtonColors(
      containerColor = MaterialTheme.colorScheme.primaryContainer,
      contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ),
    modifier = Modifier.testTag("chat-send").focusRing(),
  ) { Icon(Icons.Filled.ArrowUpward, contentDescription = "Send") }
}
