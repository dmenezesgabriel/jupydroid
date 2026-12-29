package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.port.KernelEvent
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelPickRequiredException
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.SteppingCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.util.concurrent.atomic.AtomicReference

/**
 * Running cells against the notebook's kernel: one of them, or all of them in order.
 *
 * Split out of [NotebookKernel] the third time detekt counted its functions, and the split is the
 * one the class had grown into: *running cells* keeps a queue, a stop-in-flight and a clock, while
 * what is left next door - restart, shutdown, disconnect, completion - is what you ask the kernel
 * *about itself*. Same call as [NotebookKernelSession] and [DocumentAutosave] before it.
 *
 * ```
 * NotebookCellRuns(uiState, gateway, session, scope, runs, persist = ::persist, clock, debugger).runCell(cell)
 * ```
 */
internal class NotebookCellRuns(
  private val uiState: MutableStateFlow<EditorUiState>,
  private val kernelGateway: KernelGateway,
  /** Shared with [NotebookKernel]: which kernel this is, and how it gets another. */
  private val session: NotebookKernelSession,
  private val scope: CoroutineScope,
  /**
   * A run is counted here for as long as it lasts, opening the kernel included - see
   * [ActiveCellRuns] for why the kernel starting has to be part of it.
   */
  private val activeCellRuns: ActiveCellRuns,
  /**
   * What a finished run does to the document - write it back, or mark it owed under
   * `autosave: false`; this only says a run has something to commit.
   */
  private val checkpoint: suspend () -> Unit,
  /** Injected so a test can assert on a run's duration without waiting for one. */
  private val clock: Clock,
  /** Arms a cell's breakpoints before it runs, and reports where the kernel stops. */
  private val debugger: NotebookDebugger,
  /** The note a run earns when PyPI confirms this Space's platform is why; see [PipInstallExplanation]. */
  private val explanation: PipInstallExplanation,
  /**
   * What a chord's document edit owes - the debounced save, since the insert's own run may be a
   * markdown-only claim whose checkpoint never fires. See [NotebookKernelBindings.noteEdited].
   */
  private val noteEdited: () -> Unit,
) {
  /**
   * Set while an interrupt is in flight, so the stop is reported as cancelled and not as error.
   *
   * Atomic because the press writes it on the screen's thread and the run's epilogue reads and
   * clears it on [scope], a retained run outliving the screen that stopped it (ADR-0174, ADR-0185).
   */
  private val interrupting = AtomicReference<String?>(null)

  private val _inFlight = MutableStateFlow(0)

  /**
   * This notebook's own run work in flight - [ActiveCellRuns] scoped to one kernel. The count
   * spans a whole [runCells] rather than each execute, so the markdown render's checkpoint, the
   * queue and a finished cell's trailing checkpoint write all count - which is what a detached
   * drain waits on without holding the kernel open for another notebook's run.
   */
  val inFlight: StateFlow<Int> = _inFlight.asStateFlow()

  /**
   * Runs one cell - the cell header's own Run button.
   *
   * The press selects before it runs: upstream's `_evtMouseDown` sets `activeCellIndex` and a
   * press outside the marked run deselects it (`packages/notebook/src/widget.ts:3160-3167`), the
   * same rule VS Code states as `focusNotebookCell` before execute
   * (`executeActions.ts:295-297`) - `applyingFrom`'s operand rule for the one header control that
   * did not follow it. Inside the run the head just moves; outside, the run collapses onto it.
   *
   * A run of one through [runCells] rather than a path of its own, so a markdown cell renders here
   * exactly as it does inside a Run All and there is one place that decides what running each kind
   * of cell means. A code cell still streams its output into the state as it arrives, so a
   * long-running one shows what it has printed rather than nothing until it finishes.
   */
  fun runCell(cell: Cell) {
    uiState.update { state ->
      when (cell.id in state.selectedCellIds) {
        true -> state.withCellSelected(cell.id)
        false -> {
          val collapsed = state.withSelectionCollapsed()
          collapsed.withCellSelected(cell.id)
        }
      }
    }
    scope.launch { runCells(listOf(cell)) }
  }

  /**
   * Runs a range of the notebook in order, and lets go of the selection as it starts - which is
   * what the four `run*` commands do and what [withRunStarted] carries.
   *
   * **The cells are claimed before the selection moves, not inside the coroutine.**
   * [RunRange.MARKED] is derived from the selection, so deselecting first would leave nothing to
   * run - and reading the range later would also mean running whatever the notebook looked like by
   * then rather than what the user pointed at.
   *
   * ```
   * runs.run(RunRange.ABOVE)   // everything before the head, and not the head
   * ```
   */
  fun run(range: RunRange) {
    val cells = uiState.value.cellsToRun(range)
    uiState.update { it.withRunStarted(range) }
    scope.launch { runCells(cells) }
  }

  /**
   * `run-and-advance` and `run-and-insert` - a [NotebookChordRuns] collaborator the way [NotebookKernel]
   * holds [NotebookAsks], since the commands are the same machinery plus one document move each
   * and this file is at detekt's `TooManyFunctions` cap. `::runCells` is what they run through.
   */
  internal val chords = NotebookChordRuns(uiState, scope, noteEdited, ::runCells)

  /**
   * Runs the given cells in order, stopping at the first that raises - which is what Jupyter
   * does with a queued run. Carrying on would run later cells against state the failed one
   * never produced, and their output would be wrong rather than merely absent.
   *
   * Suspending rather than launching, which is what a restart-and-run-all needs after the process
   * has been replaced.
   *
   * **Markdown is answered here rather than by the caller.** `Private.runCells` is handed every
   * widget and decides per cell what running one means (`packages/notebook/src/cellexecutor.ts`),
   * so a range stays a fact about the document and this is the one place that knows what each kind
   * of cell does when it is run.
   */
  suspend fun runCells(cells: List<Cell>) {
    /** The queue: markdown rendered up front, code cells in order. */
    suspend fun runQueue() {
      renderMarkdownIn(cells)
      val queue = cells.filter { it.kind == CellKind.CODE }
      // Claimed up front so every waiting cell says so, rather than looking un-run until its turn
      // comes. Anything still queued when one raises becomes SKIPPED.
      uiState.update { it.queueingRun(queue.map(Cell::id)) }
      for (cell in queue) {
        if (!execute(cell)) break
      }
      uiState.update { it.skippingQueued() }
    }
    _inFlight.counted { runQueue() }
  }

  /**
   * Running a markdown cell renders it - the whole of what `cellexecutor.ts` does for that kind.
   *
   * Up front rather than in turn, because there is nothing to wait for: the reference launches
   * every cell of a run together and only the code ones ever suspend.
   *
   * Saved only when the document actually changed, which is the fold coming off a hidden source -
   * `withMarkdownRendered` returns the same state otherwise, so a Run All over untouched markdown
   * does not rewrite the file for having been looked at.
   */
  private suspend fun renderMarkdownIn(cells: List<Cell>) {
    val rendering = cells.filter { it.kind == CellKind.MARKDOWN }.map { it.id }
    if (rendering.isEmpty()) return
    val before = uiState.value.cells
    uiState.update { it.withMarkdownRendered(rendering) }
    if (uiState.value.cells != before) checkpoint()
  }

  /**
   * Interrupts the kernel, which is how a running cell is stopped: the cell itself has no
   * handle on the kernel's work. Does nothing when nothing is running, since the kernel may
   * be busy with somebody else's cell.
   */
  fun stopRunningCell() {
    val running = uiState.value.runningCellId ?: return
    // Remembered rather than applied now: the cell is still executing, and the kernel will
    // report a KeyboardInterrupt through the ordinary output path. This is what tells the stop
    // apart from the user's own code raising.
    interrupting.set(running)
    // The interrupt itself: best-effort, and a refused POST is a non-event.
    suspend fun interruptKernel() {
      try {
        session.whileOpen { open -> kernelGateway.interrupt(open) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        // Interrupt is best-effort - every reference treats "nothing to interrupt" as a
        // non-event, and a refused POST must not escape the launch as an uncaught coroutine
        // failure. The run's own channel, the execute flow's events, reports what the kernel
        // actually did; `interrupting` stays the kept ask until the run's epilogue reads it.
      }
    }
    scope.launch { interruptKernel() }
  }

  /**
   * Answers the prompt [cellId]'s run is blocked on - the output area's field submitted.
   *
   * The echo is folded before the reply leaves, so it sits ahead of whatever the cell prints with
   * the answer; JupyterLab appends it in the same order (`Stdin.handleEvent` sends, then
   * `onInputRequest` adds the stream - `jupyterlab@7f0e690 packages/outputarea/src/widget.ts`).
   * A cell with no prompt is a no-op: a spent field has nobody to answer.
   *
   * ```
   * runs.answerInput("c1", "Ada")   // after the cell's KernelEvent.InputRequested
   * ```
   */
  fun answerInput(cellId: String, value: String) {
    val request = uiState.value.inputRequests[cellId] ?: return
    uiState.update { it.withInputAnswered(cellId, value) }
    scope.launch { session.whileOpen { open -> kernelGateway.replyInput(open, request, value) } }
  }

  /** Sends a step/continue command for whatever the debugger is currently stopped at. */
  fun step(command: SteppingCommand) {
    scope.launch { debugger.step(command) }
  }

  /**
   * Returns whether the cell finished without raising, which is what [runAllCells] gates on.
   *
   * The whole of it counts as a run in flight, **opening the kernel included**: on a cold app that
   * is the Space installing, the server starting and the kernel starting, and the idle backstop
   * must not read "nothing is running" through the slowest part of a run.
   */
  private suspend fun execute(cell: Cell): Boolean = activeCellRuns.whileRunning { run(cell) }

  private suspend fun run(cell: Cell): Boolean {
    // One kernel event folded into the document's state.
    fun applyEvent(event: KernelEvent) {
      uiState.update { state -> state.after(event) }
    }
    uiState.update { it.startingRun(cell.id, at = clock.instant()) }
    try {
      collectBatched(eventsFor(cell), cell.id, ::applyEvent)
    } catch (_: KernelPickRequiredException) {
      uiState.update { it.withoutExecution(cell.id).copy(kernelPickRequired = it.kernelPickRequired + 1) }
      return false
    }

    val raised = uiState.value.outputs[cell.id].orEmpty().any { it is CellOutput.Error }
    val cancelled = interrupting.getAndSet(null) == cell.id
    uiState.update { state -> state.endingRun(cell.id, clock.instant(), cancelled = cancelled, raised = raised) }
    checkpoint()
    explainMiss(cell)
    // A cancelled cell stops the queue too: the user asked for the run to stop, not for the
    // next cell to start.
    return !raised && !cancelled
  }

  /**
   * Appends the note a confirmed platform miss earns, once PyPI has answered.
   *
   * Launched rather than awaited: the answer is a network round trip, and a `Run All` must not wait
   * on it to start the next cell. The run is already finished, so the note lands on a cell whose
   * own outputs are complete - and a checkpoint of its own is what puts it in the file, since the
   * run's was written before PyPI was asked.
   */
  private fun explainMiss(cell: Cell) {
    // The note itself, once PyPI has answered; a cell with no miss has nothing to append.
    suspend fun appendExplanation() {
      val outputs = uiState.value.outputs[cell.id]
      val note = explanation.noteFor(outputs.orEmpty()) ?: return
      uiState.update { it.withOutput(cell.id, note) }
      checkpoint()
    }
    scope.launch { _inFlight.counted { appendExplanation() } }
  }

  /**
   * The cell's events, on a session [NotebookKernelSession] re-opens if its server has gone.
   *
   * Breakpoints are armed **before** the cell executes - DAP requires a debug session attached
   * ahead of `execute_request`, which is why [NotebookDebugger.startSession] runs first, inside
   * the same [NotebookKernelSession.reopeningIfStale] block that resolves the session [KernelGateway.execute]
   * itself uses. The debug-event watcher started beside it follows that same session for exactly
   * as long as the execute flow is being collected - the `finally` is what cancels it the
   * instant that stops being true, whether the cell finished or the run was interrupted.
   *
   * **The watcher is launched only when [NotebookDebugger.startSession] actually attached.** A
   * cell with no breakpoints returns `false` there and has no debug session for
   * [NotebookDebugger.watchForStop] to watch - `BaseSpaceKernelDebugger.events` throws
   * `StaleKernelSessionException` for a session that was never attached, uncaught inside the
   * coroutine [scope] launches, which crashed the app on every ordinary run before this guard
   * (found on a tablet, in a Maestro run).
   */
  private fun eventsFor(cell: Cell): Flow<KernelEvent> {
    /** The debug-event watcher, launched only when [attached] a session to watch. */
    fun watcherFor(open: KernelSession, attached: Boolean): Job? {
      if (!attached) return null
      return scope.launch { debugger.watchForStop(open, cell) }
    }

    /** [cell]'s events on one already-resolved session, with its debugger armed first. */
    suspend fun eventsOnSession(open: KernelSession, emit: suspend (KernelEvent) -> Unit) {
      // A Stop pressed while `open` was connecting found no session for `whileOpen` to ask;
      // `interrupting` is the kept ask, honored at the one point that sees both it and the
      // resolved session. Returning here leaves the kernel idle - no interrupt POST is owed -
      // and lets the run's own epilogue report the cell CANCELLED.
      if (interrupting.get() == cell.id) return
      val attached = debugger.startSession(open, cell)
      // Only the arm taken may launch: `takeIf` would start the watcher of a cell with no
      // session for it to watch.
      val watcher = watcherFor(open, attached)
      try {
        val events = kernelGateway.execute(open, cell.id, cell.source)
        events.collect(emit)
      } finally {
        watcher?.cancel()
      }
    }
    return flow {
      val collector = this
      session.reopeningIfStale { open -> eventsOnSession(open, collector::emit) }
      // A kernel that cannot be picked is not a cell failure - it is the picker's cue, so it
      // passes the failure lane by rather than landing as an error output the cell never earned.
    }.catch { failure ->
      if (failure is KernelPickRequiredException) throw failure
      emit(kernelFailure(cell.id, failure))
    }
  }
}

/** Counts [work] as run work in flight on this counter for as long as it lasts - see [NotebookCellRuns.inFlight]. */
private suspend fun <T> MutableStateFlow<Int>.counted(work: suspend () -> T): T {
  update { it + 1 }
  try {
    return work()
  } finally {
    update { it - 1 }
  }
}
