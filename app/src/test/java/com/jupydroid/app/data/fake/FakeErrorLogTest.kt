package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.model.ErrorLogEntry
import com.jupydroid.app.domain.model.ErrorLogKind
import com.jupydroid.app.domain.model.ErrorLogSummary
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors

class FakeErrorLogTest {
  @Test
  fun entriesAreHeldInTheOrderTheyWereAppended() = runTest {
    val log = FakeErrorLog()
    val first = ErrorLogEntry(timestampMillis = 1, kind = ErrorLogKind.CRASH)
    val second = ErrorLogEntry(timestampMillis = 2, kind = ErrorLogKind.ERROR)

    log.append(first)
    log.append(second)

    assertEquals(listOf(first, second), log.entries)
  }

  @Test
  fun pruningLeavesWhatWasAppended() = runTest {
    val log = FakeErrorLog()
    val held = ErrorLogEntry(timestampMillis = 1, kind = ErrorLogKind.CRASH)
    log.append(held)

    log.prune()

    assertEquals(listOf(held), log.entries)
  }

  @Test
  fun theSummaryCountsWhatWasAppendedAndHasASize() = runTest {
    val log = FakeErrorLog()
    log.append(ErrorLogEntry(timestampMillis = 1, kind = ErrorLogKind.CRASH, message = "boom"))
    log.append(ErrorLogEntry(timestampMillis = 2, kind = ErrorLogKind.ERROR, message = "bang"))

    val summary = log.summary()

    assertEquals(2, summary.entryCount)
    assertTrue("${summary.sizeBytes} bytes", summary.sizeBytes > 0)
  }

  @Test
  fun clearingLeavesNothingToSummarise() = runTest {
    val log = FakeErrorLog()
    log.append(ErrorLogEntry(timestampMillis = 1, kind = ErrorLogKind.CRASH))

    log.clear()

    assertEquals(emptyList<ErrorLogEntry>(), log.entries)
    assertEquals(ErrorLogSummary(entryCount = 0, sizeBytes = 0), log.summary())
  }

  /**
   * The uncaught-exception handler appends from the thread that crashed while the Diagnostics
   * screen reads on main; every append must land, whichever thread made it.
   */
  @Test
  fun concurrentAppendsAllLand() = runBlocking {
    val log = FakeErrorLog()
    val writers = 8
    val perWriter = 2_000
    val pool = Executors.newFixedThreadPool(writers)

    runWriters(this, pool.asCoroutineDispatcher(), log, writers, perWriter)

    pool.shutdown()
    val entries = log.entries
    assertEquals(writers * perWriter, entries.size)
  }

  private suspend fun runWriters(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    log: FakeErrorLog,
    writers: Int,
    perWriter: Int,
  ) {
    val jobs = (0 until writers).map { writer -> launchWriter(scope, dispatcher, log, writer, perWriter) }
    jobs.joinAll()
  }

  private fun launchWriter(
    scope: CoroutineScope,
    dispatcher: CoroutineDispatcher,
    log: FakeErrorLog,
    writer: Int,
    perWriter: Int,
  ): Job = scope.launch(dispatcher) { appendEntries(log, writer, perWriter) }

  private suspend fun appendEntries(log: FakeErrorLog, writer: Int, perWriter: Int) {
    repeat(perWriter) { index ->
      val stamp = (writer * perWriter + index).toLong()
      log.append(ErrorLogEntry(timestampMillis = stamp, kind = ErrorLogKind.ERROR))
    }
  }
}
