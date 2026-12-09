@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.domain.model

import com.jupydroid.app.property.StatefulRuns
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runCurrent
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.ImperativeCommand
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * How many cell runs are in flight, over the class of **interleavings** rather than the one a defect
 * report carried (ADR-0211, ADR-0213).
 *
 * The counter is what the idle backstop asks before it stops a server, so its two failure modes are
 * the expensive ones: a run that ends without giving its count back keeps the server up for ever,
 * and a count that goes below zero lets the backstop stop a server under a live cell. Both are
 * properties of a *sequence* - some runs finishing, one raising, one being cancelled - and the
 * oracle here is the set of runs the world itself started and has not seen end.
 */
class ActiveCellRunsPropertyTest {
  @Test
  fun theCountIsExactlyTheRunsStillLiveAndNeverBelowZero() {
    StatefulRuns.scenarios {
      val world = RunsWorld()
      ImperativeCommand { environment -> world.run(environment) }
    }
  }
}

/** One thing that can happen to the set of runs, one at a time. */
private enum class RunEvent { BEGIN, FINISH, FAIL, CANCEL }

/**
 * Runs started as real coroutines on virtual time, beside the list of the ones still live.
 *
 * A run counts from the instant it is started, before it produces anything, so every event is
 * followed by a scheduler step: the count is read once the run's own body has begun, which is what
 * makes "still live" and "counted" the same question.
 */
private class RunsWorld {
  private val scheduler = TestCoroutineScheduler()
  private val raised = mutableListOf<Throwable>()
  private val scope = CoroutineScope(
    SupervisorJob() + StandardTestDispatcher(scheduler) +
      CoroutineExceptionHandler { _, failure -> raised += failure },
  )
  private val runs = ActiveCellRuns()
  private val live = mutableListOf<LiveRun>()
  private var failed = 0

  fun run(environment: ImperativeCommand.Environment) {
    try {
      environment.executeCommands(commands())
      assertAgrees()
    } finally {
      scope.cancel()
    }
  }

  private fun commands(): Generator<ImperativeCommand> =
    Generator.zipWith(Generator.sampledFrom(RunEvent.entries), Generator.integers(0, 1_000)) { event, pick ->
      ImperativeCommand { perform(event, pick) }
    }

  private fun perform(event: RunEvent, pick: Int) {
    when (event) {
      RunEvent.BEGIN -> begin()
      RunEvent.FINISH -> end(Pick.FINISHED, pick)
      RunEvent.FAIL -> end(Pick.FAILED, pick)
      RunEvent.CANCEL -> end(Pick.CANCELLED, pick)
    }
  }

  private fun begin() {
    val liveRun = LiveRun()
    live += liveRun
    liveRun.job = scope.launch { liveRun.countWhileItLasts() }
    pump()
  }

  private fun end(pick: Pick, chooser: Int) {
    if (live.isEmpty()) return
    val liveRun = live.removeAt(chooser.mod(live.size))
    when (pick) {
      Pick.FINISHED -> liveRun.finish()
      Pick.FAILED -> {
        failed += 1
        liveRun.fail()
      }
      Pick.CANCELLED -> liveRun.cancel()
    }
    pump()
  }

  private fun pump() {
    scheduler.runCurrent()
    assertAgrees()
  }

  private fun assertAgrees() {
    val inFlight = runs.inFlight
    assertEquals("live ${live.size} at ${scheduler.currentTime}", live.size, inFlight.value)
    assertEquals("the run that raised", failed, raised.size)
  }

  /** How a run is made to end - the three ways one ends in the app. */
  private enum class Pick { FINISHED, FAILED, CANCELLED }

  private inner class LiveRun {
    val gate = CompletableDeferred<Unit>()
    lateinit var job: Job
    private var fails = false

    suspend fun countWhileItLasts() = runs.whileRunning {
      gate.await()
      if (fails) error("the run raised")
    }

    fun finish() = gate.complete(Unit)

    fun cancel() = job.cancel()

    fun fail() {
      fails = true
      gate.complete(Unit)
    }
  }
}
