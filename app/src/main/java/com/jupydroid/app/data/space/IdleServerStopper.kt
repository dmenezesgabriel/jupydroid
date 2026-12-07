package com.jupydroid.app.data.space

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration

/**
 * The decision half: when the app is left, the server should stop - but a backgrounded
 * computation must be allowed to finish, and a live terminal must be treated exactly the same way.
 *
 * [onAppStopped] starts (or restarts) the countdown and [onAppStarted] cancels it, so briefly
 * backgrounding does not kill the server. The countdown wants [grace] of **continuous** idleness:
 * anything that starts running restarts it. That is not caution, it is Run All, which finishes one
 * cell before starting the next and so passes through "nothing is running" between every pair of
 * them.
 *
 * The waiting is done on [cellsInFlight] and [terminalsOpen] rather than by polling, so the grace
 * is exact and a backgrounded app wakes for nothing. A terminal counts for the same reason a cell
 * does: `jupyter_server_terminals`' `current_activity()` keeps the reference server up under an
 * open shell (`serverapp.py:2602-2618`), and this app's own stopper has to agree with it.
 *
 * ```
 * val stopper = IdleServerStopper(
 *   scope = appContainer.applicationScope,
 *   cellsInFlight = appContainer.activeCellRuns.inFlight,
 *   terminalsOpen = appContainer.activeTerminals.open,
 *   stopServer = { appContainer.spaceServers.stopAll() },
 *   grace = 30.seconds,
 * )
 * ```
 */
class IdleServerStopper(
  private val scope: CoroutineScope,
  private val cellsInFlight: StateFlow<Int>,
  /** `ActiveTerminals.open`'s own shape - a count derived from the set, not a stored state. */
  private val terminalsOpen: Flow<Int>,
  private val stopServer: suspend () -> Unit,
  private val grace: Duration,
) {
  private var stopJob: Job? = null

  fun onAppStopped() {
    val activity = combine(cellsInFlight, terminalsOpen) { cells, terminals -> cells + terminals }
    stopJob?.cancel()
    stopJob = scope.launch {
      awaitIdle(activity)
      stopServer()
    }
  }

  /** Waits out the grace of continuous idleness, restarting it whenever something starts running. */
  private suspend fun awaitIdle(activity: Flow<Int>) {
    while (true) {
      activity.first { nothing -> nothing == 0 }
      if (isQuietForGrace(activity)) return
    }
  }

  /**
   * True when the grace elapsed with nothing having started **and** nothing is running now.
   *
   * The timeout's own answer cannot be the whole condition: its cancellation drops an increment
   * the counter had already applied but the collector had not delivered, so a cell that starts as
   * the grace fires would be running under the stop the timeout allows. Asking [activity] again is
   * what makes the answer current at the instant the decision is taken.
   *
   * That reading is deliberately the last step before the stop. An increment landing after it
   * starts a run against a server the app is already ending, and the stale-session re-open answers
   * that with exactly one retry (ADR-0024). Holding a lock across the stop instead would make the
   * tap wait out a server start, so the window is kept to one read rather than closed by waiting.
   */
  private suspend fun isQuietForGrace(activity: Flow<Int>): Boolean =
    withTimeoutOrNull(grace) { activity.first { running -> running > 0 } } == null && activity.first() == 0

  fun onAppStarted() {
    stopJob?.cancel()
    stopJob = null
  }
}
