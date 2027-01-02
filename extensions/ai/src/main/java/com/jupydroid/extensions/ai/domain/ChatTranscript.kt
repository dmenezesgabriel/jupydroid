package com.jupydroid.extensions.ai.domain

/**
 * One message of a chat: the user's question or an agent's answer.
 *
 * @param id unique within the chat; an agent streaming its answer sends the same id again with more
 *   of the body each time.
 * @param fromMe whether the user of this app sent it, rather than an agent.
 * @param toolCalls the agent's tool calls this message holds, in the order it made them.
 * @param sender the username it was sent by, an agent's being its persona id; null where none is known.
 * @param askedOf the persona a question was addressed to, its `metadata.to_persona`; null for an answer.
 */
data class ChatMessage(
  val id: String,
  val body: String,
  val fromMe: Boolean,
  val toolCalls: List<ToolCall> = emptyList(),
  val sender: String? = null,
  val askedOf: String? = null,
) {
  /** Whether one of its calls waits on the user to allow it. */
  val awaitsChoice: Boolean
    get() = toolCalls.any { call -> call.permission is ToolCallPermission.Pending }
}

/**
 * A tool the agent called: reading a file, running a command.
 *
 * ```
 * ToolCall(id = "c1", title = "probe.txt", status = ToolCallStatus.Running)
 * ```
 *
 * @param permission whether it waits, or waited, on the user; null when the agent ran it unasked.
 */
data class ToolCall(
  val id: String,
  val title: String,
  val status: ToolCallStatus,
  val permission: ToolCallPermission? = null,
) {
  /**
   * [status], except that a call the user rejected is [ToolCallStatus.Failed] whatever the agent then
   * reports, as jupyter-chat-components marks it (jupyter-chat-components@992c6fb
   * `src/components/grouped-tool-calls.tsx`, `ToolCallRow`'s `isRejected`).
   */
  val shownStatus: ToolCallStatus
    get() {
      val rejected = (permission as? ToolCallPermission.Resolved)?.chosen?.rejects == true
      return ToolCallStatus.Failed.takeIf { rejected } ?: status
    }
}

/** Where a [ToolCall] stands: ACP's `pending` and `in_progress` are both still [Running]. */
enum class ToolCallStatus { Running, Completed, Failed }

/**
 * A chat's messages, oldest first.
 *
 * ```
 * ChatTranscript().with(ChatMessage("q", "hello?", fromMe = true)).messages // [q]
 * ```
 *
 * @param agentWriting whether an agent is writing a reply now, which only then can be stopped.
 * @param agentModels the models the selected agent offers, as it last said; none until its session starts.
 * @param agentSettings the selected agent's general settings, as it last said; none until its session starts.
 * @param agentCommands the selected agent's slash commands, as it last said; none until it says them.
 * @param senderNames each sender's name by username, from the chat's `users` map.
 * @param agentPersonas the agents the chat lists, as the server last said; none until it says them.
 * @param agentPersonasListed whether the server's persona-list event for this chat has arrived; an
 *   empty list means no harness only once this is true, not while the event is still in flight.
 */
data class ChatTranscript(
  val messages: List<ChatMessage> = emptyList(),
  val agentWriting: Boolean = false,
  val agentModels: AgentModels = AgentModels(),
  val agentSettings: List<AgentSetting> = emptyList(),
  val agentCommands: List<AgentCommand> = emptyList(),
  val senderNames: Map<String, String> = emptyMap(),
  val agentPersonas: List<AgentPersona> = emptyList(),
  val agentPersonasListed: Boolean = false,
) {
  /** The agents the chat lists, and the one asked when the user picks none ([AgentPersonas.current]). */
  val agents: AgentPersonas get() = AgentPersonas.of(agentPersonas, messages)

  /**
   * Whether the server has listed no agent persona and the chat holds no shown message: the Space
   * has no ACP harness installed, so the chat has no one to ask until one is.
   *
   * ```
   * ChatTranscript(agentPersonasListed = true).awaitsHarnessInstallation // true
   * ChatTranscript().awaitsHarnessInstallation // false: the list has not arrived yet
   * ```
   */
  val awaitsHarnessInstallation: Boolean
    get() = agentPersonasListed && agentPersonas.isEmpty() && messagesShown.isEmpty()

  /**
   * [messages] without those that have neither text nor a tool call: jupyter-ai's ACP client creates
   * every message of an agent's with an empty body, and one that holds the agent's tool calls keeps it,
   * the calls being in its metadata (`usr/lib/python3.12/site-packages/jupyter_ai_acp_client/tool_call_manager.py`
   * in the shipped rootfs). jupyter-chat draws one under its sender's name
   * (jupyter-chat@9e02bb70 `packages/jupyter-chat/src/components/messages/messages.tsx`); here one with
   * nothing in it would be a blank bubble, and would stack the next of its sender's under no text.
   */
  val messagesShown: List<ChatMessage> get() = messages.filter { it.body.isNotEmpty() || it.toolCalls.isNotEmpty() }

  /**
   * Which agent wrote [message]: its sender's name, or its username while the `users` map names it not,
   * as jupyter-chat falls back (jupyter-chat@2c224bc `packages/jupyter-chat/src/components/messages/header.tsx`).
   * Null for the user's own, which jupyter-chat draws with no name.
   */
  fun senderName(message: ChatMessage): String? {
    if (message.fromMe) return null
    return message.sender?.let { senderNames[it] ?: it }
  }

  /**
   * Whether a call waits on the user to allow it. The agent is inside a turn until it is answered, so
   * a question asked now would cancel that turn and the request with it (`prompt_and_reply` in
   * `usr/lib/python3.12/site-packages/jupyter_ai_acp_client/default_acp_client.py`, in the shipped
   * rootfs).
   */
  val awaitingChoice: Boolean
    get() = messagesShown.any { message -> message.awaitsChoice }

  /**
   * The name drawn above each of [messagesShown], in its order: [senderName], unless the message shown
   * before is the same sender's, which jupyter-chat then stacks it under with no name of its own
   * (`packages/jupyter-chat/src/model.ts`, `stackMessages`, on by default in
   * `packages/jupyterlab-chat-extension/schema/factory.json`).
   */
  val namesAbove: List<String?>
    get() {
      val shown = messagesShown
      return shown.mapIndexed { index, message ->
        val before = shown.getOrNull(index - 1)
        val stacked = before != null && !before.fromMe && before.sender == message.sender
        senderName(message).takeIf { !stacked }
      }
    }

  /**
   * [message] in place of the one with its id, or beneath the others if it is new: jupyterlab-chat
   * sends a new message and an update to one in the same frame (jupyterlab_chat 0.25.2 `ws_messages.py`,
   * `ServerMessageMessage`).
   */
  fun with(message: ChatMessage): ChatTranscript {
    val index = messages.indexOfFirst { it.id == message.id }
    if (index < 0) return copy(messages = messages + message)
    return copy(messages = messages.toMutableList().apply { set(index, message) })
  }
}
