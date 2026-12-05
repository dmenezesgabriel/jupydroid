package com.jupydroid.extensions.ai

import com.jupydroid.extensions.ai.domain.AgentChat
import com.jupydroid.extensions.ai.domain.ChatTranscript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * A chat's readings collected while a test works: the one environment every open-chat test shares.
 *
 * `launch { flow.collect { … } }` is two nested lambdas before the test does anything, so a test that
 * then waits inside it reaches the third level (ADR-0188). Both units keep that collection in one
 * named place, and every chat test asks for it here rather than spelling it again.
 *
 * ```
 * val readings = Channel<ChatTranscript>(Channel.UNLIMITED)
 * val collecting = collectEach(chat.transcript()) { readings.send(it) }
 * ```
 */
internal fun <T> CoroutineScope.collectEach(flow: Flow<T>, onEach: suspend (T) -> Unit): Job =
  launch { flow.collect { onEach(it) } }

/**
 * Runs [check] with [chat] and the channel its readings land in, then stops collecting.
 *
 * The `withTimeout` body every open-chat test needs: the `try`/`finally` that releases the collector
 * is one level when it lives here, and a third when it is written inside the timeout's lambda.
 *
 * ```
 * runBlocking { withTimeout(TIMEOUT_MILLIS) { collectWhileOpen(chat, check) } }
 * ```
 */
internal suspend fun CoroutineScope.collectWhileOpen(
  chat: AgentChat,
  check: suspend (AgentChat, ReceiveChannel<ChatTranscript>) -> Unit,
) {
  val transcripts = Channel<ChatTranscript>(Channel.UNLIMITED)
  val collecting = collectEach(chat.transcript()) { transcripts.send(it) }
  try {
    check(chat, transcripts)
  } finally {
    collecting.cancel()
  }
}
