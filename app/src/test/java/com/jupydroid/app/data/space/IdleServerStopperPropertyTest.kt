@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import com.jupydroid.app.property.StatefulRuns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runCurrent
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.ImperativeCommand
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * When a backgrounded Space's server stops, over the class of **runs of events** rather than the
 * one sequence a defect report carried (ADR-0211, ADR-0213).
 *
 * The grace is thirty seconds of *continuous* idleness, so the class is every interleaving of
 * going away, coming back, a cell or a terminal starting and ending, and time passing - and the
 * member that broke (`GAP-238`) was a run landing at the instant the grace expired.
 *
 * The oracle is the other shape from the class under test: [IdleServerStopper] waits on flows and
 * restarts a timeout, while [IdleWorld] only knows the instant the current idle stretch began and
 * what follows from it. It asserts nothing but the instants `stopServer` was called at, which is
 * what a Space's processes can observe.
 */
class IdleServerStopperPropertyTest {
  @Test
  fun theServerStopsExactlyWhenTheGraceOfContinuousIdlenessEnds() {
    StatefulRuns.scenarios {
      val world = IdleWorld(GRACE)
      ImperativeCommand { environment -> world.run(environment) }
    }
  }

  private companion object {
    val GRACE = 30.seconds
  }
}

/** One thing that can happen to the countdown, one at a time. */
private enum class IdleEvent {
  APP_STOPPED,
  APP_STARTED,
  CELL_STARTED,
  CELL_ENDED,
  TERMINAL_OPENED,
  TERMINAL_CLOSED,
  ADVANCE,
  ADVANCE_TO_THE_GRACE,
  SETTLE,
}

/**
 * The countdown on virtual time, beside the deadline a simpler reading of the same rule predicts.
 *
 * The protocol is the platform's, not a convenience: [IdleEvent.ADVANCE] moves time and leaves a
 * task due **exactly** at the arrival instant to the next step, so the events that land on that
 * instant - a run starting, the app returning, the countdown itself - are generated in both
 * orders. [IdleEvent.SETTLE] runs that pending work with nothing interleaved.
 *
 * [IdleEvent.ADVANCE_TO_THE_GRACE] is the generator aimed where the class's defects live (ADR-0211:
 * a property that needs more iterations to fail is one whose generator is not aimed): uniform
 * advances make landing on the deadline exactly a near-impossible draw, and a run landing there is
 * the member that broke.
 */
private class IdleWorld(private val grace: Duration) {
  private val scheduler = TestCoroutineScheduler()
  private val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
  private val cells = MutableStateFlow(0)
  private val terminals = MutableStateFlow(0)
  private val stops = mutableListOf<Long>()
  private val stopper = IdleServerStopper(
    scope = scope,
    cellsInFlight = cells,
    terminalsOpen = terminals,
    stopServer = { stops += scheduler.currentTime },
    grace = grace,
  )

  private var liveCells = 0
  private var liveTerminals = 0
  private var away = false

  /** When the current stretch of continuous idleness began, if the app is away and idle. */
  private var idleSince: Long? = null

  /** Whether this departure's one stop already happened; the stopper does not re-arm by itself. */
  private var stoppedThisAway = false
  private val expectedStops = mutableListOf<Long>()

  fun run(environment: ImperativeCommand.Environment) {
    try {
      environment.executeCommands(commands())
      settle()
    } finally {
      scope.cancel()
    }
  }

  fun commands(): Generator<ImperativeCommand> =
    Generator.zipWith(Generator.sampledFrom(IdleEvent.entries), Generator.integers(0, 45_000)) { event, milliseconds ->
      ImperativeCommand { perform(event, milliseconds) }
    }

  private fun perform(event: IdleEvent, milliseconds: Int) {
    when (event) {
      IdleEvent.APP_STOPPED -> appStopped()
      IdleEvent.APP_STARTED -> appStarted()
      IdleEvent.CELL_STARTED -> cellStarted()
      IdleEvent.CELL_ENDED -> cellEnded()
      IdleEvent.TERMINAL_OPENED -> terminalOpened()
      IdleEvent.TERMINAL_CLOSED -> terminalClosed()
      IdleEvent.ADVANCE -> advanceBy(milliseconds)
      IdleEvent.ADVANCE_TO_THE_GRACE -> advanceToTheGrace()
      IdleEvent.SETTLE -> settle()
    }
  }

  private fun appStopped() {
    stopper.onAppStopped()
    away = true
    stoppedThisAway = false
    val now = scheduler.currentTime
    idleSince = now.takeIf { activity() == 0 }
    settle()
  }

  private fun appStarted() {
    stopper.onAppStarted()
    away = false
    idleSince = null
    settle()
  }

  private fun cellStarted() {
    liveCells += 1
    cells.value = liveCells
    activityChanged()
    settle()
  }

  private fun cellEnded() {
    if (liveCells == 0) return
    liveCells -= 1
    cells.value = liveCells
    activityChanged()
    settle()
  }

  private fun terminalOpened() {
    liveTerminals += 1
    terminals.value = liveTerminals
    activityChanged()
    settle()
  }

  private fun terminalClosed() {
    if (liveTerminals == 0) return
    liveTerminals -= 1
    terminals.value = liveTerminals
    activityChanged()
    settle()
  }

  /**
   * An activity change re-arms the countdown only while it is still owed.
   *
   * Once this departure's stop has happened nothing re-arms it until the app departs again, and a
   * change that leaves nothing running starts the grace at that instant rather than earlier.
   */
  private fun activityChanged() {
    if (!away) return
    val now = scheduler.currentTime
    idleSince = now.takeIf { !stoppedThisAway && activity() == 0 }
  }

  private fun activity(): Int = liveCells + liveTerminals

  private fun advanceBy(milliseconds: Int) {
    scheduler.advanceTimeBy(milliseconds.toLong())
    drainBeforeNow()
  }

  /** Stops the clock exactly at the instant this stretch's grace ends, if one is running. */
  private fun advanceToTheGrace() {
    val since = idleSince ?: return
    val due = since + grace.inWholeMilliseconds
    if (due <= scheduler.currentTime) return
    scheduler.advanceTimeBy(due - scheduler.currentTime)
    drainBeforeNow()
  }

  /** Runs what is due at this instant, then compares the two readings. */
  private fun settle() {
    scheduler.runCurrent()
    drainUpToNow()
    assertAgrees()
  }

  /**
   * What the platform's own reading allows: an advance runs the tasks due strictly **before** its
   * new instant, and a step at the instant runs the ones due exactly then.
   */
  private fun drainBeforeNow() = drain(includeNow = false)

  private fun drainUpToNow() = drain(includeNow = true)

  /** Records the stop this departure is owed once virtual time has reached its deadline. */
  private fun drain(includeNow: Boolean) {
    val since = idleSince ?: return
    val due = since + grace.inWholeMilliseconds
    val reached = due < scheduler.currentTime || includeNow && due == scheduler.currentTime
    if (stoppedThisAway || !reached) return
    expectedStops += due
    stoppedThisAway = true
    idleSince = null
  }

  private fun assertAgrees() {
    assertEquals("stops by ${scheduler.currentTime}, away=$away, idle since $idleSince", expectedStops, stops)
  }
}
