@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Space
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.fail
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/**
 * Which thread a walk's entry reaches the cell on, and what may interleave with that write.
 *
 * Apart from [NotebookHistoryTest], which asserts what the session *is* - when one opens, what ends
 * it, how it grows, where the cursor lands. These two facts need their own threads and therefore
 * their own scheduler and their own held-open doubles; neither test below can answer the other's
 * question, and neither can be written with `advanceUntilIdle`.
 */
class NotebookHistoryThreadTest {
  private val space = Space(id = "base", name = "Base", kernels = emptyList())

  /**
   * The reset has to be atomic with the **write**, not only with the cursor and the tail.
   *
   * The defect this pins: `NotebookHistory.commit` took the generation under the monitor and then
   * handed the entry to the caller's field code. That code resolves the focused field when it runs
   * (`FocusedCellInput`'s `replaceAll`), so a reset landing between the check and the write could
   * have the old walk put its entry into the cell focus moved to. The gate holds the write open, the
   * reset arrives in that window, and the cell the reset's focus moved to must stay untouched.
   *
   * A reset cannot return while the write is under way: the monitor the generation is checked under
   * is the one that makes the pair one step. The proof is the reset thread's own state - seen parked
   * on that monitor while the write is held - never a wait for a duration, which measures the host.
   */
  @Test
  fun aResetDuringTheWriteCannotMoveItIntoTheNextCell() = walkWhileResetArrives()

  /**
   * The entry reaches the cell on the **screen's** thread, never on the walk's.
   *
   * `into` is `FocusedCellInput.replaceAll`, which resolves the attached `TextFieldState` - a
   * `mutableStateOf` whose attach and detach are the screen's - and edits it. The walk runs on the
   * notebook's kernel scope, `applicationScope`'s `Dispatchers.IO` pool, so the write has to be
   * dispatched to the thread that owns the field. Nothing throws when it is not: Compose accepts a
   * snapshot write from any thread, which is why this is a test and not a crash report.
   *
   * Two real threads rather than `advanceUntilIdle` - the claim is *which* thread runs the write,
   * and a dispatcher that runs work inline would answer with the walk's thread and call it a pass.
   */
  @Test
  fun theEntryReachesTheCellOnTheScreensThread() {
    val screenWorker = AtomicReference<Thread?>()
    val screenThread = Executors.newSingleThreadExecutor { work ->
      Thread(work, "the-screen").also(screenWorker::set)
    }
    val walkThread = Executors.newSingleThreadExecutor { work -> Thread(work, "the-walk") }
    Dispatchers.setMain(screenThread.asCoroutineDispatcher())
    try {
      // The **thread**, not its name: coroutine debug mode appends `@coroutine#N` to a thread that
      // runs a coroutine, so a name comparison answers for the host's debug flag, not the write.
      val arrived = walkOnTheScreensThread(walkThread.asCoroutineDispatcher())
      assertSame("the entry was written on ${arrived.name}", screenWorker.get(), arrived)
    } finally {
      Dispatchers.resetMain()
      screenThread.shutdown()
      walkThread.shutdown()
    }
  }

  /** One walk on [walkDispatcher], answering the thread its entry was written on. */
  private fun walkOnTheScreensThread(walkDispatcher: ExecutorCoroutineDispatcher): Thread = runBlocking {
    val walk = historyOver(listOf("x = 1"), CoroutineScope(walkDispatcher), Dispatchers.Main)
    val wroteOn = CompletableDeferred<Thread>()
    walk.recallPrevious("") { wroteOn.complete(Thread.currentThread()) }
    withTimeout(SCREEN_WAIT) { wroteOn.await() }
  }

  private fun walkWhileResetArrives() {
    val gate = GatedWrite()
    val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    try {
      walkOn(dispatcher, gate)
    } finally {
      gate.releaseWrite()
      dispatcher.close()
    }
    gate.assertOnlyTheFirstCellWasWritten()
  }

  private fun walkOn(dispatcher: ExecutorCoroutineDispatcher, gate: GatedWrite) = runBlocking {
    // The write inline on the walk's thread: this test is about the monitor, and a dispatch would
    // put its own scheduling between the check and the write it is holding open.
    val walk = historyOver(
      listOf("x = 1", "x + 1"),
      CoroutineScope(dispatcher),
      UnconfinedTestDispatcher(),
    )
    walk.recallPrevious("") { entry -> gate.write(entry) }
    driveResetDuringTheWrite(walk, gate)
  }

  /** The window itself: the walk is in `into`, and the reset must wait for it rather than move it. */
  private fun driveResetDuringTheWrite(walk: NotebookHistory, gate: GatedWrite) {
    gate.awaitWriteStarted()
    val reset = gate.startReset(walk)
    try {
      gate.awaitResetParkedOnTheHistoryMonitor(reset)
    } finally {
      gate.releaseWrite()
    }
    gate.awaitWriteFinished()
    reset.join()
  }

  /**
   * The walk on a real dispatcher, with its screen dispatcher named: the ordering between `reset()`
   * and the write is only observable when they do not share a scheduler, and which thread reached
   * the cell only when the screen's is a thread of its own.
   */
  private suspend fun historyOver(
    entries: List<String>,
    scope: CoroutineScope,
    screenDispatcher: CoroutineDispatcher,
  ): NotebookHistory {
    val gateway = ScriptedHistoryGateway(entries)
    val session = NotebookKernelSession(gateway, space) { "n.ipynb" }
    session.open()
    return NotebookHistory(session, gateway, scope, screenDispatcher)
  }

  /**
   * A cell write held open, so a reset can arrive between the generation check and the write.
   *
   * [write] is the caller's `into`: it records the thread that holds the history's monitor, signals
   * that the walk reached the field, waits for the test to let it proceed, then resolves the focused
   * cell at that moment - the behaviour of `FocusedCellInput.replaceAll`, which reads whichever field
   * is attached when it runs. [startReset] models the cell change in the order the screen makes it
   * (`cellFocusChanged`): `reset()` first, then focus in the other cell.
   */
  private class GatedWrite {
    private val entered = CountDownLatch(1)
    private val mayProceed = CountDownLatch(1)
    private val writeFinished = CountDownLatch(1)
    private var focusedCell = "first"
    private val cells = mutableMapOf<String, String>()

    /** The thread inside [write]'s `into`, which is the thread holding the history's monitor. */
    @Volatile private var writingOn: Thread? = null

    fun write(entry: String) {
      writingOn = Thread.currentThread()
      entered.countDown()
      mayProceed.await()
      cells[focusedCell] = entry
      writeFinished.countDown()
    }

    fun awaitWriteStarted() = entered.await()

    fun startReset(history: NotebookHistory): Thread = thread {
      history.reset()
      focusedCell = "second"
    }

    /**
     * Polls the platform's record of the reset thread until it is parked on the monitor the walk
     * holds. A reset that returns instead is the defect: its thread is gone before it ever blocked,
     * which an earlier one-second wait used to guess at and could miss on a loaded host.
     *
     * `getId()` rather than JDK 19's `threadId()`: the unit-test worker runs on Java 17, where it is
     * the same value.
     */
    @Suppress("DEPRECATION")
    fun awaitResetParkedOnTheHistoryMonitor(reset: Thread) {
      val walk = checkNotNull(writingOn) { "the write never started" }
      val threads = ManagementFactory.getThreadMXBean()
      val pollUntil = threads.currentThreadCpuTime + PARK_CPU_BUDGET_NANOS
      while (threads.currentThreadCpuTime < pollUntil) {
        val observed = threads.getThreadInfo(reset.id) ?: throw AssertionError(
          "the reset returned while the walk still held the write, so the entry can land in the next cell",
        )
        val parked = observed.threadState == Thread.State.BLOCKED && observed.lockOwnerId == walk.id
        if (parked) return
        Thread.yield()
      }
      fail("the reset neither parked on the history's monitor nor returned; the write and the reset are not one step")
    }

    fun awaitWriteFinished() = writeFinished.await()

    fun releaseWrite() {
      mayProceed.countDown()
    }

    fun assertOnlyTheFirstCellWasWritten() {
      assertEquals("x + 1", cells["first"])
      assertFalse("the reset's cell must be untouched, got ${cells["second"]}", cells.containsKey("second"))
    }
  }

  private companion object {
    /**
     * Bounds the state poll by this thread's CPU time, never the host's wall clock; the pass
     * condition is the observed state, and this only turns a hang into a failure.
     */
    const val PARK_CPU_BUDGET_NANOS = 5_000_000_000L

    /**
     * How long the screen's thread gets to receive the write before the walk is called lost. The
     * pass condition is the thread itself, so this only turns a walk that never arrived into a
     * failure instead of a hung test.
     */
    val SCREEN_WAIT = 10.seconds
  }
}
