package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import com.jupydroid.app.domain.port.KernelEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Forwards a run's events to [apply], joining stream chunks of the same name that arrive within
 * [STREAM_BATCH_MILLIS] of the first into one [KernelEvent.Output]. A progress bar that calls flush
 * per repaint sent 4000 stream events, each re-rendering the growing text and recomposing the
 * notebook; one output per window keeps the text identical while cutting state updates to frame
 * rate. The window is measured from the first chunk of a batch, so a continuous stream still
 * updates while it runs; non-stream events flush the pending batch before they are applied, and
 * closing the flow flushes what is pending.
 */
internal suspend fun collectBatched(events: Flow<KernelEvent>, cellId: String, apply: (KernelEvent) -> Unit) {
  val channel = Channel<KernelEvent>(Channel.UNLIMITED)
  coroutineScope {
    val producer = launchProducer(events, channel)
    try {
      StreamBatchLoop(channel, cellId, apply).run()
    } finally {
      channel.cancel()
      producer.cancel()
    }
  }
}

private fun CoroutineScope.launchProducer(events: Flow<KernelEvent>, channel: Channel<KernelEvent>): Job =
  launch {
    events.collect { channel.send(it) }
    channel.close()
  }

internal const val STREAM_BATCH_MILLIS = 33L

/** One producer's event loop; the state of the batch currently being joined lives here. */
private class StreamBatchLoop(
  private val channel: Channel<KernelEvent>,
  private val cellId: String,
  private val apply: (KernelEvent) -> Unit,
) {
  private val pending = StringBuilder()
  private var pendingName: StreamName? = null
  private var closed = false
  private var next: KernelEvent? = null

  suspend fun run() {
    try {
      drain()
    } finally {
      flush()
    }
  }

  private suspend fun drain() {
    while (!closed) {
      val event = next ?: receive()
      next = null
      if (event == null) return
      handle(event)
    }
  }

  private suspend fun handle(event: KernelEvent) {
    val stream = event.streamOutput()
    if (stream == null) {
      apply(event)
      return
    }
    pendingName = stream.name
    pending.append(stream.text)
    withTimeoutOrNull(STREAM_BATCH_MILLIS) { collectUntilWindowEnds() }
    flush()
  }

  private suspend fun collectUntilWindowEnds() {
    while (true) {
      val event = receive() ?: return
      val stream = event.streamOutput()
      if (stream == null || stream.name != pendingName) {
        next = event
        return
      }
      pending.append(stream.text)
    }
  }

  private suspend fun receive(): KernelEvent? {
    val received = channel.receiveCatching()
    if (received.isClosed) {
      closed = true
      return null
    }
    return received.getOrThrow()
  }

  private fun flush() {
    val name = pendingName ?: return
    val text = pending.toString()
    pending.setLength(0)
    pendingName = null
    apply(KernelEvent.Output(cellId, CellOutput.Stream(name, text)))
  }
}

private fun KernelEvent.streamOutput(): CellOutput.Stream? =
  ((this as? KernelEvent.Output)?.output as? CellOutput.Stream)
