@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.SpaceShellRun
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/**
 * What the pending-restore ViewModel asks of [com.jupydroid.app.domain.port.SpaceShell]: one run
 * of the record's own script at [PendingRestoreViewModel.open], the marked names it printed, and
 * nothing left once the run is over.
 */
class PendingRestoreViewModelTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val shell = FakeSpaceShell()

  /** What the model draws now - the one thing a person can observe of it. */
  private fun PendingRestoreViewModel.state(): PendingRestoreState = uiState.value

  /** The lines a run prints, then a clean exit - the record's own shape. */
  private fun answering(lines: List<String>): List<SpaceShellEvent> =
    lines.map { SpaceShellEvent.Output(it) } + SpaceShellEvent.Finished(0)

  /** [names] as the script prints them: one marked line each. */
  private fun marked(vararg names: String): List<String> = names.map { "$PENDING_RESTORE_MARK$it" }

  /** Opens [model] on base, waits for the read, and returns the run it made. */
  private fun TestScope.readOnce(model: PendingRestoreViewModel): SpaceShellRun {
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val runs = shell.runs
    return runs.last()
  }

  /** The record's names come back in the order the record holds them - it is written sorted. */
  @Test
  fun openReadsTheSpacesRecord() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { answering(marked("gcc", "jq", "nodejs")) }
    val run = readOnce(model)
    val state = model.state()
    assertEquals(listOf("gcc", "jq", "nodejs"), state.names)
    assertNull(state.failure)
    assertEquals(BASE_SPACE.id, run.spaceId)
    assertEquals(pendingRestoreScript(), run.script)
    assertEquals(PENDING_RESTORE_TIMEOUT, run.timeout)
  }

  /** Nothing pending is nothing to say: an absent record prints nothing, so the state is empty. */
  @Test
  fun aRecordWithNoNamesReadsEmpty() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { answering(emptyList()) }
    readOnce(model)
    assertEquals(PendingRestoreState(), model.state())
  }

  /**
   * A shell that did not answer echoes the script, and none of its lines is a package: only a
   * marked line is a name, so a fake kernel's echo never draws the script as what to re-add.
   */
  @Test
  fun anUnmarkedLineIsNotAName() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { answering(pendingRestoreScript().lines()) }
    readOnce(model)
    assertEquals(PendingRestoreState(), model.state())
  }

  /** Every open asks again: a record cleared while the dialog was closed is not drawn from the last answer. */
  @Test
  fun openAsksAgainAndStartsFromEmpty() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { answering(marked("nodejs")) }
    readOnce(model)
    val first = model.state()
    assertEquals(listOf("nodejs"), first.names)
    shell.eventsFor = { answering(emptyList()) }
    readOnce(model)
    val runs = shell.runs
    assertEquals(2, runs.size)
    assertEquals(PendingRestoreState(), model.state())
  }

  /**
   * A port that refuses is not an empty record: the state says why, so a Space whose shell cannot
   * run is not reported as "nothing to re-add".
   */
  @Test
  fun aRefusedRunIsReportedInThePortsWords() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { throw IllegalArgumentException("no Space has 'base'; expected one of [base]") }
    readOnce(model)
    assertEquals(
      PendingRestoreState(failure = "no Space has 'base'; expected one of [base]"),
      model.state(),
    )
  }

  /** Dismiss ends the read and clears what it had - the dialog's close is not a cached answer. */
  @Test
  fun dismissEndsTheReadAndClearsIt() = runTest {
    val model = PendingRestoreViewModel(shell)
    shell.eventsFor = { awaitCancellation() }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    model.dismiss()
    advanceUntilIdle()
    val runs = shell.runs
    assertEquals(PendingRestoreState(), model.state())
    assertEquals("dismiss must cancel the run it started", 1, runs.size)
  }

  /** The script is the record's path and a marked line per name: no name ever reaches it as code. */
  @Test
  fun theScriptReadsTheRecordTheRestoreWrites() {
    assertEquals(
      """
      #!/bin/sh
      record=/.jupydroid/apk-restore-pending
      [ -f "${'$'}record" ] || exit 0
      while read -r name; do
        echo "pending-restore:${'$'}name"
      done < "${'$'}record"
      """.trimIndent(),
      pendingRestoreScript(),
    )
  }
}
