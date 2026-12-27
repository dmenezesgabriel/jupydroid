@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import com.jupydroid.app.domain.model.withOutputFolded
import com.jupydroid.app.domain.port.KernelEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Streaming output batching: chunks of one stream arriving within the 33 ms window become one
 * state update, but a continuous stream still lands repeatedly while the cell runs instead of
 * waiting for it to finish. Order before non-stream events (clear_output, counts, idle) is kept.
 */
class StreamBatchingTest {
  private fun stream(text: String, name: StreamName = StreamName.STDOUT) =
    KernelEvent.Output("c1", CellOutput.Stream(name, text))

  private suspend fun appliedFrom(events: Flow<KernelEvent>): List<KernelEvent> {
    val applied = mutableListOf<KernelEvent>()
    collectBatched(events, "c1") { applied += it }
    return applied
  }

  private fun tickingStream(): Flow<KernelEvent> = flow {
    for (at in 0 until 20) {
      delay(10)
      emit(stream("$at"))
    }
  }

  private fun carriageReturnChunks(): Flow<KernelEvent> = flow {
    val chunks = listOf("\rprogress   0%", "\rprogress  50%", "\rprogress 100%", "\nDONE\n")
    for (chunk in chunks) {
      emit(stream(chunk))
      delay(1)
    }
  }

  @Test
  fun chunksOfOneStreamInsideTheWindowArriveAsOneOutput() = runTest {
    val events = flow {
      emit(stream("a"))
      delay(5)
      emit(stream("b"))
      delay(5)
      emit(stream("c"))
    }

    assertEquals(listOf(stream("abc")), appliedFrom(events))
  }

  @Test
  fun continuousStreamUpdatesWhileTheCellStillRuns() = runTest {
    val applied = mutableListOf<Pair<Long, String>>()
    collectBatched(tickingStream(), "c1") { event ->
      val text = (event as KernelEvent.Output).output as CellOutput.Stream
      applied += testScheduler.currentTime to text.text
    }
    val first = applied.first()

    assertEquals((0 until 20).joinToString(""), applied.joinToString("") { it.second })
    assertTrue("the first update lands before the 200 ms flow ends", first.first < 80)
    assertTrue("a continuous stream is not held until the cell finishes", applied.size > 1)
  }

  @Test
  fun severalStreamsKeepTheirOrderWhenTheNameChanges() = runTest {
    val events = flow {
      emit(stream("out1"))
      delay(1)
      emit(stream("err1", StreamName.STDERR))
      delay(1)
      emit(stream("out2"))
    }

    assertEquals(
      listOf(stream("out1"), stream("err1", StreamName.STDERR), stream("out2")),
      appliedFrom(events),
    )
  }

  @Test
  fun aNonStreamEventFlushesThePendingStreamBeforeIt() = runTest {
    val events = flow {
      emit(stream("a"))
      delay(1)
      emit(KernelEvent.ExecutionCount("c1", 2))
      delay(1)
      emit(stream("b"))
    }

    assertEquals(
      listOf(stream("a"), KernelEvent.ExecutionCount("c1", 2), stream("b")),
      appliedFrom(events),
    )
  }

  @Test
  fun clearOutputStaysBetweenTheStreamsItSeparates() = runTest {
    val clear = KernelEvent.Output("c1", CellOutput.ClearOutput())
    val events = flow {
      emit(stream("before"))
      delay(1)
      emit(clear)
      delay(1)
      emit(stream("after"))
    }

    assertEquals(listOf(stream("before"), clear, stream("after")), appliedFrom(events))
  }

  @Test
  fun aStreamChunkThatArrivesAfterIdleStillLands() = runTest {
    val events = flow {
      emit(stream("early"))
      emit(KernelEvent.Idle)
      emit(stream("late"))
    }

    assertEquals(listOf(stream("early"), KernelEvent.Idle, stream("late")), appliedFrom(events))
  }

  @Test
  fun aPauseLongerThanTheWindowFlushesBeforeTheNextChunk() = runTest {
    val events = flow {
      emit(stream("a"))
      delay(40)
      emit(stream("b"))
    }

    assertEquals(listOf(stream("a"), stream("b")), appliedFrom(events))
  }

  @Test
  fun carriageReturnProgressChunksLandAsTheSameFoldedOutput() = runTest {
    val chunks = listOf("\rprogress   0%", "\rprogress  50%", "\rprogress 100%", "\nDONE\n")
    val applied = appliedFrom(carriageReturnChunks())
    val joined = (applied.single() as KernelEvent.Output).output
    val batchedFold = listOf(joined).fold(emptyList<CellOutput>()) { outputs, chunk -> outputs.withOutputFolded(chunk) }
    val directFold = chunks.fold(emptyList<CellOutput>()) { outputs, chunk ->
      outputs.withOutputFolded(CellOutput.Stream(StreamName.STDOUT, chunk))
    }

    assertEquals(directFold, batchedFold)
    assertEquals("progress 100%\nDONE\n", (batchedFold.single() as CellOutput.Stream).text)
  }
}
