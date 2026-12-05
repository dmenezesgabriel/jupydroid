@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.StaleKernelSessionException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * `notebook:access-previous-history-entry` and `notebook:access-next-history-entry`, from the cell
 * being edited (`packages/notebook/src/actions.tsx:2613-2643`).
 *
 * What is asserted here is the **session**: when one is opened, what ends it, how it grows, and
 * what reaches the cell. Where in a filtered list the cursor lands is [NotebookHistoryCursorTest]'s.
 */
class NotebookHistoryTest {
  private val space = Space(id = "base", name = "Base", kernels = emptyList())
  private lateinit var gateway: ScriptedHistoryGateway
  private lateinit var history: NotebookHistory

  /** What the focused field was last given, which is the only thing either command produces. */
  private var inCell: String? = null

  /**
   * Typing must not boot a Python runtime nobody asked for - the rule
   * [NotebookKernel.completionsAt] states, applied to the other read-only ask on the socket.
   */
  @Test
  fun previous_asksNothingOfAKernelThatWasNeverOpened() = runTest {
    historyOver(listOf("x = 1"), withAnOpenKernel = false)

    assertNull(previous())
    assertTrue("no kernel may be opened by a history key, got ${gateway.batches}", gateway.batches.isEmpty())
  }

  @Test
  fun previous_putsTheMostRecentEntryInTheCell() = runTest {
    historyOver(listOf("x = 1", "x + 1"))

    assertEquals("x + 1", previous())
  }

  @Test
  fun previous_walksBackOneEntryPerTap() = runTest {
    historyOver(listOf("x = 1", "x + 1"))
    previous()

    assertEquals("x = 1", previous())
  }

  @Test
  fun next_returnsTheWayItCame() = runTest {
    historyOver(listOf("x = 1", "x + 1"))
    previous()
    previous()

    assertEquals("x + 1", next())
  }

  @Test
  fun next_pastTheEndRestoresWhatWasBeingTyped() = runTest {
    historyOver(listOf("x = 1"))
    previous(placeholder = "half typ")

    assertEquals("half typ", next(placeholder = "half typ"))
  }

  /**
   * **Departure, and the reference's guard is a JavaScript accident rather than a decision.**
   * `updateEditor` returns on `!content` (`history.ts:217`), and the comment beside `back()` says
   * what that is for - *"This shouldn't ever be undefined as setFilter will always be run first"*
   * (`:187`). It catches `''` only because the empty string is falsy. Transcribed literally it
   * would mean walking back out of an **empty** cell and never being able to walk forward into it
   * again, which is the commonest way into this feature and a control with no way back. Here
   * `NotebookHistoryCursor.current` is non-null by construction, so there is no null to guard.
   */
  @Test
  fun next_pastTheEndEmptiesACellThatStartedEmpty() = runTest {
    historyOver(listOf("x = 1"))
    previous()

    assertEquals("", next())
  }

  /** `fetchBatch` (`history.ts:247-273`): the tail grows by ten, rather than paging from a cursor. */
  @Test
  fun previous_asksForALongerTailOnceItHasWalkedTheOneItHas() = runTest {
    historyOver((1..25).map { "line $it" })

    repeat(WALKS_PAST_THE_FIRST_BATCH) { previous() }

    assertEquals(listOf(10, 20), gateway.batches)
  }

  @Test
  fun previous_reachesAnEntryOnlyTheLongerTailHeld() = runTest {
    historyOver((1..25).map { "line $it" })

    repeat(WALKS_PAST_THE_FIRST_BATCH) { previous() }

    // Eleven steps back from the newest of twenty-five: the first ten are the batch it started
    // with, and `line 15` is the one the second ask had to fetch.
    assertEquals("line 15", inCell)
  }

  /**
   * Tapping past the oldest entry stays on it rather than walking off the list - and asks the
   * kernel again each time, which is the reference's own behaviour: `fetchBatch` runs on every
   * overshoot (`history.ts:182-184`). A kernel that had nothing more a moment ago may have run
   * something since, and remembering otherwise would be inventing state the reference does not
   * keep. Asserted rather than left implicit, because it is the kind of thing a later reader would
   * otherwise "fix".
   */
  @Test
  fun previous_pastTheOldestEntryStaysOnItAndAsksAgain() = runTest {
    historyOver(listOf("only"))

    repeat(3) { previous() }

    assertEquals("only", inCell)
    assertEquals(listOf(10, 20, 30), gateway.batches)
  }

  /**
   * `onTextChange` -> `reset()` (`history.ts:313-319`): typing starts a new session, so the next
   * tap offers the most recent entry again and filters against what is in the cell *now*.
   */
  @Test
  fun typing_startsAFreshSession() = runTest {
    historyOver(listOf("x = 1", "x + 1"))
    previous()
    previous()

    history.sourceReported("z")

    assertEquals("x + 1", previous(placeholder = "z"))
  }

  /**
   * `_setByHistory` (`history.ts:314-317`): the edit history itself just made must not reset the
   * session, or every tap would be the first and the walk could never leave the newest entry.
   */
  @Test
  fun theWriteHistoryItselfMadeDoesNotResetTheSession() = runTest {
    historyOver(listOf("x = 1", "x + 1"))
    previous()

    // What `CodeCellField` reports back once its debounce elapses - the very text just written.
    history.sourceReported("x + 1")

    assertEquals("x = 1", previous())
  }

  /**
   * Leaving the cell ends the session - a **narrowing** of the reference, which binds its editor
   * once and keeps `_hasSession` across a cell change (`history.ts:160-170`), so walking forward
   * to the end writes the *first* cell's placeholder into whichever cell has the caret now. The
   * placeholder belongs to a cell, and restoring it into a different one is a control that lies.
   */
  @Test
  fun leavingTheCell_startsAFreshSession() = runTest {
    historyOver(listOf("x = 1", "x + 1"))
    previous()
    previous()

    history.reset()

    assertEquals("x + 1", previous())
  }

  /** A kernel that has run nothing offers what the cell already holds, so nothing changes. */
  @Test
  fun previous_offersWhatIsAlreadyThereForAKernelThatHasRunNothing() = runTest {
    historyOver(emptyList())

    assertEquals("typed", previous(placeholder = "typed"))
  }

  /**
   * The idle backstop stops the server while the app lives on, so a session the notebook holds can outlive
   * the process that knew about it. A history key must then do **nothing** rather than crash or
   * start a runtime: `StaleKernelSessionException` is an `IllegalStateException` precisely so a
   * caller with nothing to say about it keeps working (its own docstring says so), and
   * reconnecting here would boot a server to answer a keystroke.
   */
  @Test
  fun previous_isSilentWhenTheServerBehindTheSessionHasStopped() = runTest {
    historyOver(listOf("x = 1"))
    gateway.stale = true

    assertNull(previous())
  }

  /**
   * And a failure **mid-walk** ends the walk rather than leaving it half open, which is the only
   * path that needs the reset - a walk that never opened has nothing to drop.
   *
   * Asserted on the tail lengths asked for, because that is what separates the two behaviours: a
   * kept cursor would go on asking for ever-longer tails of a kernel that is gone (10, 20, 30),
   * where an ended one starts again from the first batch.
   */
  @Test
  fun aFailureMidWalkEndsTheWalkRatherThanLeavingItHalfOpen() = runTest {
    historyOver(listOf("only"))
    previous()
    gateway.stale = true
    previous()

    gateway.stale = false
    previous()

    assertEquals(listOf(10, 20, 10), gateway.batches)
  }

  /**
   * Two taps before the first answer comes back must still walk two entries.
   *
   * Not hypothetical and not about the fake: `executionHistory` is a websocket round trip, so it
   * suspends, and walking back several entries by tapping quickly is *the* way this feature is
   * used. Without serialisation both taps see no walk in progress, both open one, and the second
   * overwrites the first - so two taps move one entry and the second is silently lost.
   */
  @Test
  fun twoTapsBeforeTheFirstAnswerStillWalkTwoEntries() = runTest {
    historyOver(listOf("x = 1", "x + 1"))

    history.recallPrevious("") { inCell = it }
    history.recallPrevious("") { inCell = it }
    advanceUntilIdle()

    assertEquals("x = 1", inCell)
  }

  /**
   * A cell change or a keystroke landing while the tail is being fetched must beat the answer.
   *
   * `reset()` arrives on the screen's thread; `executionHistory` is a websocket round trip on the
   * run's scope, so the two interleave. If the answer is allowed to publish afterwards it re-seats
   * a cursor over a tail nobody re-read and writes the old cell's entry into the cell that has the
   * caret now - the walk would then continue with a placeholder belonging to a cell the user left.
   * The next tap asking for the first batch again is what says the reset survived the answer.
   */
  @Test
  fun aResetWhileTheTailIsBeingFetchedIsNotUndoneByItsAnswer() = runTest {
    val held = HeldHistoryGateway(listOf("x = 1", "x + 1"))
    historyOverGateway(held)
    held.holdNextFetch()
    history.recallPrevious("") { inCell = it }
    // The walk is now suspended inside `executionHistory`, which is the only moment the race is
    // possible: a reset before it started would simply be the one it starts under.
    runCurrent()
    history.reset()
    held.release()
    advanceUntilIdle()

    assertNull("a walk a reset interrupted must write nothing into the cell, got $inCell", inCell)
    // The next tap is a fresh session: it asks for the first batch again, and filters against the
    // text this cell holds rather than the placeholder of the cell the walk was left in.
    assertEquals("x = 1", previous(placeholder = "x + 1"))
    assertEquals(listOf(10, 10), held.batches)
  }

  /** The same window reached by typing, which is `sourceReported` -> `reset` (`history.ts:313`). */
  @Test
  fun typingWhileTheTailIsBeingFetchedWritesNothingIntoTheCell() = runTest {
    val held = HeldHistoryGateway(listOf("x = 1", "x + 1"))
    historyOverGateway(held)
    held.holdNextFetch()
    history.recallPrevious("") { inCell = it }
    runCurrent()
    history.sourceReported("z")
    held.release()
    advanceUntilIdle()

    assertNull("typing over a walk must not be undone by its answer, got $inCell", inCell)
    // The next tap filters against the text the cell holds now, which is the fresh walk's own.
    assertEquals("x + 1", previous(placeholder = "z"))
    assertEquals(listOf(10, 10), held.batches)
  }

  /**
   * And the grown tail goes with it: a reset mid-`fetchBatch` must not leave the batch it replaced,
   * or the next tap would ask for a tail sized for a walk that no longer exists.
   */
  @Test
  fun aResetWhileALongerTailIsBeingFetchedLosesTheBatchItReplaced() = runTest {
    val held = HeldHistoryGateway(listOf("only"))
    historyOverGateway(held)
    history.recallPrevious("") { inCell = it }
    advanceUntilIdle()
    assertEquals("only", inCell)

    inCell = null
    held.holdNextFetch()
    history.recallPrevious("") { inCell = it }
    // Past the oldest entry, so the tap refuses to move and asks for a longer tail - and holds there.
    runCurrent()
    history.reset()
    held.release()
    advanceUntilIdle()

    assertNull("the abandoned walk's longer tail must not write, got $inCell", inCell)
    assertEquals(listOf(10, 20), held.batches)
    previous()
    assertEquals(listOf(10, 20, 10), held.batches)
  }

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
    val walk = historyOver(listOf("x = 1", "x + 1"), CoroutineScope(dispatcher))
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

  // --- the doubles -------------------------------------------------------------------------

  private suspend fun TestScope.historyOver(entries: List<String>, withAnOpenKernel: Boolean = true) {
    gateway = ScriptedHistoryGateway(entries)
    historyOverGateway(gateway, withAnOpenKernel)
  }

  /**
   * The same walk on a real dispatcher, for the one test that needs a second thread: the ordering
   * between `reset()` and the caller's write is only observable when they do not share a scheduler.
   */
  private suspend fun historyOver(entries: List<String>, scope: CoroutineScope): NotebookHistory {
    gateway = ScriptedHistoryGateway(entries)
    val session = NotebookKernelSession(gateway, space) { "n.ipynb" }
    session.open()
    return NotebookHistory(session, gateway, scope)
  }

  private suspend fun TestScope.historyOverGateway(answering: KernelGateway, withAnOpenKernel: Boolean = true) {
    val session = NotebookKernelSession(answering, space) { "n.ipynb" }
    // What running a cell would already have done. History never opens one itself.
    if (withAnOpenKernel) session.open()
    history = NotebookHistory(session, answering, this)
  }

  /** Taps the key and settles, since the fetch and the write happen on a launched job. */
  private fun TestScope.previous(placeholder: String = ""): String? {
    history.recallPrevious(placeholder) { inCell = it }
    advanceUntilIdle()
    return inCell
  }

  private fun TestScope.next(placeholder: String = ""): String? {
    history.recallNext(placeholder) { inCell = it }
    advanceUntilIdle()
    return inCell
  }

  /** Answers a fixed history, records the tail lengths it was asked for, and can refuse. */
  private class ScriptedHistoryGateway(
    private val recorded: List<String>,
    /** Whether the server behind this session has stopped, as the idle backstop can make it. */
    var stale: Boolean = false,
  ) : KernelGateway by FakeKernelGateway() {
    val batches = mutableListOf<Int>()

    override suspend fun executionHistory(session: KernelSession, entries: Int): List<String> {
      // Recorded before the refusal, not after: what was *asked for* is what says whether a failed
      // walk was ended or kept, and an ask that throws still says which.
      batches += entries
      // The real one is a websocket round trip and suspends; a double that answered without ever
      // suspending would hide every ordering question this class has.
      yield()
      if (stale) throw StaleKernelSessionException(session.id)
      return recorded.takeLast(entries)
    }
  }

  /**
   * Answers a fixed history, and can hold the next fetch open so a reset can land mid-walk.
   *
   * A `CompletableDeferred` rather than a delay, because what is being tested is the interleaving
   * the test controls - not how long the fetch takes.
   */
  private class HeldHistoryGateway(private val recorded: List<String>) : KernelGateway by FakeKernelGateway() {
    val batches = mutableListOf<Int>()
    private var gate: CompletableDeferred<Unit>? = null

    fun holdNextFetch() {
      gate = CompletableDeferred()
    }

    fun release() {
      gate?.complete(Unit)
      gate = null
    }

    override suspend fun executionHistory(session: KernelSession, entries: Int): List<String> {
      batches += entries
      gate?.await()
      return recorded.takeLast(entries)
    }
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
    /** One tap onto the newest entry, then ten more - the eleventh runs off the first batch of ten. */
    const val WALKS_PAST_THE_FIRST_BATCH = 11

    /**
     * Bounds the state poll by this thread's CPU time, never the host's wall clock; the pass
     * condition is the observed state, and this only turns a hang into a failure.
     */
    const val PARK_CPU_BUDGET_NANOS = 5_000_000_000L
  }
}
