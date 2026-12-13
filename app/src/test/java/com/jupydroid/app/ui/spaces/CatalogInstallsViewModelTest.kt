@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogInstallsViewModelTest : CatalogInstallsFixture() {
  /** The catalog's rows are there before any probe answers, each still probing and installable-idle. */
  @Test
  fun theCatalogRowsAreThereBeforeAnyProbeAnswers() {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)

    assertEquals(CHAT_HARNESS_CATALOG, model.uiState.value.rows.map { it.entry })
    model.uiState.value.rows.forEach { row ->
      assertTrue(row.probe is CatalogProbeState.Probing)
      assertEquals(CatalogInstallState.Idle, row.install)
    }
  }

  /** Opening probes every catalog harness in the given Space, each bounded by the probe's own timeout. */
  @Test
  fun openProbesEveryCatalogHarnessInTheSpace() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CHAT_HARNESS_CATALOG.size, shell.runs.size)
    CHAT_HARNESS_CATALOG.forEach { catalogHarness ->
      val run = probeRunOf(shell, catalogHarness)
      assertEquals(BASE_SPACE.id, run.spaceId)
      assertEquals(CATALOG_PROBE_TIMEOUT, run.timeout)
      assertTrue(model.row(catalogHarness.id).probe is CatalogProbeState.Answered)
    }
  }

  /** A second open probes the Space it is given, not the first one's. */
  @Test
  fun openProbesTheSpaceItIsGiven() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open("space-1")
    advanceUntilIdle()
    model.open("space-2")
    advanceUntilIdle()

    val secondBatch = shell.runs.drop(CHAT_HARNESS_CATALOG.size)
    assertEquals(CHAT_HARNESS_CATALOG.size, secondBatch.size)
    assertTrue(secondBatch.all { it.spaceId == "space-2" })
  }

  @Test
  fun aProbeThatFindsNothingReadsNotInstalled() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("opencode").probe)
  }

  /** opencode's persona reads `--version` too, so an in-range semver is part of "installed". */
  @Test
  fun aProbeThatFindsAnInRangeVersionReadsInstalled() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = ::absentProbeEvents, probe = catalogProbeEvents(run)) }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(installedAnswer(), model.row("opencode").probe)
  }

  /** A run that ends without the probe's markers did not answer - the row says so, not "checking". */
  @Test
  fun aProbeThatDoesNotAnswerFailsTheRow() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { listOf(SpaceShellEvent.Finished(0)) }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertTrue(model.row("opencode").probe is CatalogProbeState.Failed)
  }

  /** A refused run is the port's own words on the row, as every other surface shows refusals. */
  @Test
  fun aProbeTheShellRefusesFailsTheRowInThePortsWords() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { throw IllegalArgumentException("no Space has id 'space-404'") }

    model.open("space-404")
    advanceUntilIdle()

    val failed = model.row("opencode").probe as CatalogProbeState.Failed
    assertTrue(failed.message.contains("space-404"))
  }

  /** The install runs the port's script bytes - the same string the section shows - bounded. */
  @Test
  fun anInstallRunsThePortsScriptBounded() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = ::cleanInstallEvents) }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val installScript = scripts.installScript(harness("opencode"))

    model.install(harness("opencode"))
    advanceUntilIdle()

    val run = shell.runs.single { it.script == installScript }
    assertEquals(BASE_SPACE.id, run.spaceId)
    assertEquals(CATALOG_INSTALL_TIMEOUT, run.timeout)
  }

  /**
   * While the script runs, the row carries its output lines as they arrive - a person watches the
   * install work rather than a spinner alone.
   */
  @Test
  fun anInstallStreamsItsOutputLinesIntoTheRow() = runTest {
    val gate = CompletableDeferred<Unit>()
    val gated = GatedSpaceShell()
    val model = CatalogInstallsViewModel(gated, scripts, CHAT_HARNESS_CATALOG)
    gated.eventsFor = streamingOrAbsent(gate)
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    model.install(harness("opencode"))
    advanceUntilIdle()

    val running = model.row("opencode").install as CatalogInstallState.Running
    assertEquals(listOf("fetching opencode 1.19.3", "fetch-seconds=8.1"), running.lines)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(CatalogInstallState.Idle, model.row("opencode").install)
  }

  /**
   * A clean exit re-probes the harness - "installed" is a live answer, never the install's own
   * say-so - and the row goes back to idle with the new presence.
   */
  @Test
  fun aCleanInstallReprobesTheHarness() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = reprobeAnswersInstalled()
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("opencode").probe)
    model.install(harness("opencode"))
    advanceUntilIdle()

    assertEquals(CatalogInstallState.Idle, model.row("opencode").install)
    assertEquals(installedAnswer(), model.row("opencode").probe)
  }

  /**
   * A probe still in flight when the install starts is cancelled: its answer would describe the
   * Space before the install, and landing after the re-probe it would read installed as absent.
   */
  @Test
  fun anInstallCancelsTheHarnessesPendingProbe() = runTest {
    val staleProbeRelease = CompletableDeferred<Unit>()
    val gated = GatedSpaceShell()
    val model = CatalogInstallsViewModel(gated, scripts, CHAT_HARNESS_CATALOG)
    gated.eventsFor = staleFirstProbe(staleProbeRelease)
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    model.install(harness("opencode"))
    advanceUntilIdle()
    staleProbeRelease.complete(Unit)
    advanceUntilIdle()

    assertEquals(installedAnswer(), model.row("opencode").probe)
  }

  /** A non-zero exit keeps the output's tail - what a person needs to see why it failed. */
  @Test
  fun aFailedInstallKeepsTheTailOfItsOutput() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = ::failedInstallEvents) }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    model.install(harness("opencode"))
    advanceUntilIdle()

    val failed = model.row("opencode").install as CatalogInstallState.Failed
    assertEquals(3, failed.exitCode)
    assertTrue(failed.excerpt.contains("npm ERR! Log files were not written"))
  }

  /** A run that never produced an exit is the port's refusal, not an exit code. */
  @Test
  fun anInstallTheShellRefusesIsReportedInThePortsWords() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = refusingInstallEvents) }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    model.install(harness("opencode"))
    advanceUntilIdle()

    val refused = model.row("opencode").install as CatalogInstallState.Refused
    assertTrue(refused.message.contains("proot refused 'base'"))
  }

  /** Dismissing the dialog cancels the install's collection - the scripts resume on a re-run. */
  @Test
  fun dismissCancelsARunningInstall() = runTest {
    var installCollectCancelled = false
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = hangingInstallEvents { installCollectCancelled = true }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("opencode").probe)
    model.install(harness("opencode"))
    advanceUntilIdle()
    assertTrue(model.row("opencode").install is CatalogInstallState.Running)

    model.dismiss()
    advanceUntilIdle()

    assertTrue(installCollectCancelled)
    assertEquals(CatalogInstallState.Idle, model.row("opencode").install)
  }

  /** A second tap while an install runs does not start a second one. */
  @Test
  fun aSecondInstallOfTheSameHarnessIsRefusedWhileOneRuns() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = hangingInstallEvents()
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val installScript = scripts.installScript(harness("opencode"))

    model.install(harness("opencode"))
    model.install(harness("opencode"))
    advanceUntilIdle()

    assertEquals(1, shell.runs.count { it.script == installScript })
  }

  /** Before the dialog opens there is no Space to install into - the tap does nothing. */
  @Test
  fun anInstallBeforeOpenDoesNothing() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)

    model.install(harness("opencode"))
    advanceUntilIdle()

    assertTrue(shell.runs.isEmpty())
  }
}
