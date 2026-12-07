package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.port.KernelGateway
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * The cell being edited, walking through what the kernel has run -
 * `notebook:access-previous-history-entry` and `notebook:access-next-history-entry`.
 *
 * Beside [NotebookCellRuns] under [NotebookKernel] and for its reason: this needs the session and
 * nothing else the notebook holds, and it has state of its own - a cursor, a batch size and the
 * text it last wrote - that no other part of the kernel wants. Unlike the runs it is **exposed**
 * rather than delegated through, because three more methods on [NotebookKernel] is a class about
 * two things; "the notebook's kernel" is still the one handle a screen holds to reach it.
 *
 * **It never opens a kernel**, which is [NotebookAsks.completionsAt]'s rule applied to the other
 * read-only ask on the socket: tapping a key while typing must not boot a Python runtime - seconds
 * and ~143 MB - that the user never asked for by running a cell.
 *
 * ```
 * kernel.history.recallPrevious(placeholder = field.text) { entry -> input.replaceAll(entry) }
 * ```
 */
class NotebookHistory(
  private val session: NotebookKernelSession,
  private val kernelGateway: KernelGateway,
  private val scope: CoroutineScope,
  /**
   * The thread the cell is written on, which is the screen's because the field the entry lands in
   * is. Injected rather than read from [Dispatchers] at the write so a test can point it at a real
   * thread and answer *which* one ran the write; the app passes nothing (ADR-0208).
   */
  private val screenDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
  /**
   * Guards [cursor], [entries], [batch], [generation] and [wrote]'s ordering against them, and the
   * cell write that ends a walk.
   *
   * The walk runs on the notebook's kernel scope - `applicationScope`, a `Dispatchers.IO` pool -
   * while [reset] arrives on the screen's thread (a keystroke's debounced report, a caret leaving
   * the cell). One monitor for the whole walk, per ADR-0185's multi-field shape: the three move
   * together, and a reset is one step against them. No suspension is ever held under it.
   */
  private val state = Any()

  /** The walk in progress, or null when the next tap starts one - the reference's `_hasSession`. */
  private var cursor: NotebookHistoryCursor? = null

  /** The tail asked for so far, so a longer one can be told from the same one arriving again. */
  private var entries: List<String> = emptyList()
  private var batch = FIRST_BATCH

  /**
   * Which walk owns the fields above: [reset] bumps it, and a tap captures it before it may suspend.
   *
   * A publish point re-checks it under [state] and drops its answer when it moved. Without that the
   * answer of a walk the user already left would land after the reset - re-seating a cursor over a
   * tail nobody re-read, with a placeholder belonging to a cell that no longer has the caret - and
   * the entry would be written into whichever field is focused by then.
   */
  private var generation = 0

  /**
   * The text this object last put in the cell - the reference's `_setByHistory` (`history.ts:375`)
   * as a value rather than a flag.
   *
   * A flag would be enough for the reference, whose editor reports synchronously. `CodeCellField`
   * reports on a 150 ms debounce, so the edit caused by a write can arrive after the *next* tap
   * has been made; comparing the text is what stays true whenever it lands. Atomic because [walk]
   * writes it on the run's scope while [sourceReported] reads it on the screen's thread
   * (ADR-0185).
   */
  private val wrote = AtomicReference<String?>(null)

  /**
   * One walk at a time, because a tap is not instant.
   *
   * `executionHistory` is a websocket round trip and suspends, and walking back several entries by
   * tapping quickly is *the* way this feature is used. Without this both taps see no walk in
   * progress, both open one, and the second overwrites the first - two taps moving one entry, with
   * the second silently lost. Measured rather than feared: the test fails without it.
   *
   * **The reference does not serialise**, and this is a departure rather than a transcription: its
   * `back()` is equally `async` (`history.ts:179-189`). It gets away with it because its editor
   * reports synchronously and its history arrives over a connection already open; neither is true
   * here.
   */
  private val walking = Mutex()

  /**
   * Puts the previous entry in the cell - one step older per tap, oldest last.
   *
   * [placeholder] is what the cell holds **now**, and it is read from the field rather than from
   * the notebook for [CellEditorText]'s reason: the caret and the freshest text belong to the
   * field, and an edit reaches the model on a debounce. It is used only when a session opens; a
   * walk already in progress keeps the placeholder it started with, as the reference's does.
   *
   * [into] is called with the entry, and not called at all when there is no kernel to ask.
   */
  fun recallPrevious(placeholder: String, into: (String) -> Unit) = walk(placeholder, into) { at, mine ->
    // `--cursor`, then a longer tail if that ran off the start (`history.ts:181-184`).
    //
    // **No second `back()` after the fetch**, which is what this loop got wrong when it was one:
    // `fetchBatch` re-seats the cursor *one entry older than the oldest it had* - that is what the
    // `+1` in its own arithmetic is for (`:265-266`) - so stepping again walked past an entry
    // every time a batch ran out.
    if (!at.back()) fetchLongerTail(at, mine)
  }

  /** Puts the next entry in the cell, and what was being typed once the walk reaches its end. */
  fun recallNext(placeholder: String, into: (String) -> Unit) = walk(placeholder, into) { at, _ -> at.forward() }

  /**
   * Ends the walk in progress, so the next tap starts a new one against the cell as it is now.
   *
   * Called when the caret leaves the cell. A **narrowing** of the reference, which binds its
   * editor once and keeps the session across a cell change (`history.ts:160-170`) - so walking
   * forward to the end there writes the first cell's placeholder into whichever cell has the caret
   * now. The placeholder belongs to a cell.
   *
   * **And it interrupts a walk already in flight**, rather than only the next one: the generation
   * it bumps is what a suspended tap compares against, so an answer that arrives afterwards is
   * dropped instead of publishing a cursor and writing an entry into the cell that has the caret
   * now.
   */
  fun reset() {
    synchronized(state) {
      cursor = null
      entries = emptyList()
      batch = FIRST_BATCH
      generation++
      // Inside the monitor with the fields it belongs to: the write this marks and the reset are
      // one step, so the field's own report can never be mistaken for an edit.
      wrote.set(null)
    }
  }

  /**
   * The cell reported its text - `onTextChange` (`history.ts:313-319`).
   *
   * Ends the walk, **unless this is the edit the walk itself made**. Without that guard every tap
   * would be the first one and the cursor could never leave the newest entry.
   */
  fun sourceReported(source: String) {
    if (source == wrote.get()) return
    reset()
  }

  /**
   * Opens a session if there is none, moves the cursor with [step], and hands the entry to [into].
   *
   * [step] is given the generation this tap started under, so a fetch it triggers can tell whether
   * the walk it belongs to still exists.
   *
   * A failure is silence rather than a crash, which is [NotebookAsks.completionsAt]'s rule: a
   * socket dying is worth reporting while a cell runs and worth ignoring while somebody types.
   */
  private fun walk(placeholder: String, into: (String) -> Unit, step: suspend (NotebookHistoryCursor, Int) -> Unit) {
    scope.launch { walkLocked(placeholder, into, step) }
  }

  /** The walk itself, serialized against every other one; an unreachable kernel only resets. */
  @Suppress("SwallowedException") // a kernel that cannot say what it ran has nothing to offer, which is not an error
  private suspend fun walkLocked(
    placeholder: String,
    into: (String) -> Unit,
    step: suspend (NotebookHistoryCursor, Int) -> Unit,
  ) {
    walking.withLock {
      val mine = synchronized(state) { generation }
      try {
        val at = openedCursor(placeholder, mine) ?: return@withLock
        step(at, mine)
        commit(at, mine, into)
      } catch (unreachable: IllegalStateException) {
        reset()
      }
    }
  }

  /**
   * Hands the entry to the cell as the last step of the monitor that checked the generation, on the
   * screen's thread.
   *
   * Dispatched to [screenDispatcher] because the cell is the screen's: [into] is
   * `FocusedCellInput.replaceAll`, which resolves the attached `TextFieldState` - a Compose state
   * whose `attach`/`detach` are the screen's - and edits it, while this walk runs on the notebook's
   * kernel scope, an IO pool. Nothing throws when it is written from there, which is what makes the
   * thread the whole of the claim (ADR-0208).
   *
   * The write is inside [state] rather than after it because the caller's field code resolves the
   * focused field when it runs: a reset landing between the check and the write could move the old
   * walk's entry into the cell focus moved to. A reset that arrives first bumps the generation and
   * this drops the entry; one that arrives during the write waits for it to finish, so the entry
   * only ever reaches the cell that held the caret when the walk committed. The dispatch is outside
   * the monitor and [into] is a field's own `edit` and never suspends, so no suspension is held
   * under it (ADR-0185).
   */
  private suspend fun commit(at: NotebookHistoryCursor, mine: Int, into: (String) -> Unit) {
    // Read before the monitor: the cursor belongs to this walk alone, and taking `state` first
    // would put one of the cursor's own reads under a lock the others are not under - which reads
    // as a race in the race survey, where the ownership it cannot see is the answer.
    val entry = at.current
    withContext(screenDispatcher) { writeIfMine(entry, mine, into) }
  }

  /**
   * The generation check, the marker and the cell write, as one step under [state].
   *
   * Apart from [commit] so the dispatch and the guarded write are two flat functions rather than a
   * block inside a block: neither is comprehensible without the other, and nesting them reads as
   * two conditions where there is one.
   */
  private fun writeIfMine(entry: String, mine: Int, into: (String) -> Unit) {
    synchronized(state) {
      if (generation != mine) return
      wrote.set(entry)
      into(entry)
    }
  }

  /** The walk in progress, or a new one over a fresh tail - and null when no kernel is open. */
  private suspend fun openedCursor(placeholder: String, mine: Int): NotebookHistoryCursor? {
    val held = synchronized(state) { cursor }
    val open = session.opened
    if (held != null || open == null) return held
    val tail = kernelGateway.executionHistory(open, FIRST_BATCH)
    // Built outside the monitor: the cursor owns itself, and publishing it is the one step that
    // needs `state` - constructing it there would put its own writes under a lock its later uses
    // are not under, which reads as a race in the race survey.
    val fresh = NotebookHistoryCursor(tail, placeholder)
    return synchronized(state) {
      val stillMine = generation == mine
      if (stillMine) {
        entries = tail
        batch = FIRST_BATCH
        cursor = fresh
      }
      fresh.takeIf { stillMine }
    }
  }

  /**
   * Asks the kernel for a longer tail and re-seats the cursor in it - `fetchBatch`
   * (`history.ts:247-273`), recursion included.
   *
   * Two different reasons to stop, and the reference distinguishes them: a tail that grew by
   * nothing means the kernel has no more to give, and a re-seating that still lands short of the
   * list means this batch was not enough - `if (this._cursor < 0)` guarded by
   * `_history.length > oldHistory.length` (`:268-272`). Only the second is worth another ask.
   *
   * It asks again on **every** overshoot, including one at an oldest entry it has already reached.
   * That is the reference's behaviour rather than an oversight here: a kernel with nothing more a
   * moment ago may have run something since, and remembering otherwise would be inventing state
   * the reference does not keep.
   */
  private suspend fun fetchLongerTail(at: NotebookHistoryCursor, mine: Int) {
    val open = session.opened ?: return
    // Grown and kept even when the tail it brings is no longer - the reference's own arithmetic.
    val nextBatch = synchronized(state) {
      if (generation != mine) return
      (batch + FIRST_BATCH).also { batch = it }
    }
    val longer = kernelGateway.executionHistory(open, nextBatch)
    val grew = synchronized(state) {
      val larger = generation == mine && longer.size > entries.size
      if (larger) entries = longer
      larger
    }
    if (grew && !at.grownTo(longer)) fetchLongerTail(at, mine)
  }

  private companion object {
    /** `_requestBatchSize` (`history.ts:99`), and the step it grows by (`:248`). */
    const val FIRST_BATCH = 10
  }
}
