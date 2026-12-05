@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.SpaceShellRun
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.CatalogVersion
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.probeScript
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration

/**
 * What a catalog installs ViewModel asks of [SpaceShell] and [InstallScripts]: a probe of every
 * entry of the catalog it is constructed over when the Space's Settings opens, and one bounded
 * install per installable entry whose streamed output, re-probe and failure the rows report.
 */
class CatalogInstallsViewModelTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val shell = FakeSpaceShell()
  private val scripts = FakeInstallScripts()

  private fun harness(id: String) = CHAT_HARNESS_CATALOG.first { it.id == id }

  private fun CatalogInstallsViewModel.row(id: String) = uiState.value.rows.first { it.entry.id == id }

  /**
   * The events this run answers with: [probe]'s when it asks whether a harness is installed,
   * [install]'s when it runs the install - asked lazily, so an arm that throws or awaits runs only
   * for its own kind of run.
   */
  private fun SpaceShellRun.answerWith(
    install: () -> List<SpaceShellEvent>,
    probe: List<SpaceShellEvent> = absentProbeEvents(),
  ): List<SpaceShellEvent> = when (isProbe()) {
    true -> probe
    false -> install()
  }

  /** The single run [entry]'s probe made, so a test can read the Space and the bound it asked for. */
  private fun probeRunOf(shell: FakeSpaceShell, entry: CatalogEntry): SpaceShellRun {
    val runs = shell.runs
    return runs.single { it.script == entry.probeScript() }
  }

  /** opencode's probe finds an in-range version; every other harness of the catalog finds nothing. */
  private fun catalogProbeEvents(run: SpaceShellRun): List<SpaceShellEvent> = when (run.script == opencodeProbeScript) {
    true -> installedProbeEvents("1.19.3")
    false -> absentProbeEvents()
  }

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

  /** Opening also fetches each harness's install script - the bytes the expander shows before anything runs. */
  @Test
  fun openLoadsEachHarnesssScriptForTheExpander() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    CHAT_HARNESS_CATALOG.forEach { catalogHarness ->
      val expected = scripts.installScript(catalogHarness)
      assertEquals(CatalogScriptState.Ready(expected), model.row(catalogHarness.id).script)
    }
  }

  /**
   * The run's script is the string the row shows, not a second ask of the port: a port whose
   * answer changes per call would hand a re-fetch different bytes, and the row's are the ones
   * a person read.
   */
  @Test
  fun anInstallRunsTheScriptBytesTheRowShows() = runTest {
    val changing = FirstThenDifferentScripts()
    val model = CatalogInstallsViewModel(shell, changing, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = ::cleanInstallEvents) }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val shown = (model.row("opencode").script as CatalogScriptState.Ready).text

    model.install(harness("opencode"))
    advanceUntilIdle()

    assertTrue(shell.runs.any { it.script == shown })
    assertTrue(shell.runs.none { it.script == "refetched-opencode" })
  }

  /** The same asks over the shell catalog: every catalog shell is probed in the given Space. */
  @Test
  fun aShellCatalogProbesItsShells() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(TERMINAL_SHELL_CATALOG, model.uiState.value.rows.map { it.entry })
    TERMINAL_SHELL_CATALOG.forEach { shellEntry ->
      val run = probeRunOf(shell, shellEntry)
      assertEquals(BASE_SPACE.id, run.spaceId)
      assertTrue(model.row(shellEntry.id).probe is CatalogProbeState.Answered)
    }
  }

  /** `sh` ships in the image - it is probed like any row but never read for a script. */
  @Test
  fun aNonInstallableEntryIsProbedAndOffersNoScript() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("sh").probe)
    assertEquals(CatalogScriptState.NotOffered, model.row("sh").script)
  }

  /** The image's own shell offers no install: `install` refuses it before asking the port. */
  @Test
  fun aNonInstallableEntryCannotBeInstalled() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val probes = shell.runs.size

    model.install(TERMINAL_SHELL_CATALOG.first { it.id == "sh" })
    advanceUntilIdle()

    assertEquals(probes, shell.runs.size)
  }

  /** A script the port cannot read fails its own row only - the probe still answers for the Space. */
  @Test
  fun aScriptThePortCannotReadFailsTheRowAndTheProbeStillAnswers() = runTest {
    val model = CatalogInstallsViewModel(shell, FailingInstallScripts("opencode"), CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    val failed = model.row("opencode").script as CatalogScriptState.Failed
    assertTrue(failed.message.contains("opencode"))
    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("opencode").probe)
    assertTrue(model.row("claude-agent-acp").script is CatalogScriptState.Ready)
  }
}

/** A probe run is the only one whose script carries the probe's own marker prefix. */
private fun SpaceShellRun.isProbe() = script.contains("catalog-probe:")

private val opencodeProbeScript = CHAT_HARNESS_CATALOG.first { it.id == "opencode" }.probeScript()

private fun installedAnswer() = CatalogProbeState.Answered(CatalogPresence.Installed(CatalogVersion(1, 19, 3)))

private fun absentProbeEvents() = listOf(
  SpaceShellEvent.Output("catalog-probe:absent"),
  SpaceShellEvent.Finished(0),
)

private fun installedProbeEvents(version: String) = listOf(
  SpaceShellEvent.Output("catalog-probe:path=/usr/local/bin/opencode"),
  SpaceShellEvent.Output("opencode $version"),
  SpaceShellEvent.Output("catalog-probe:version-rc=0"),
  SpaceShellEvent.Finished(0),
)

private fun cleanInstallEvents() = listOf(
  SpaceShellEvent.Output("installing"),
  SpaceShellEvent.Finished(0),
)

private fun failedInstallEvents() = listOf(
  SpaceShellEvent.Output("npm ERR! code 1"),
  SpaceShellEvent.Output("npm ERR! Log files were not written"),
  SpaceShellEvent.Finished(3),
)

/** The first opencode probe answers absent, every later one installed - the shape a re-probe sees. */
private fun reprobeAnswersInstalled(): suspend (SpaceShellRun) -> List<SpaceShellEvent> {
  var opencodeProbes = 0
  return { run ->
    var events = absentProbeEvents()
    when {
      !run.isProbe() -> events = cleanInstallEvents()
      run.script == opencodeProbeScript && ++opencodeProbes > 1 -> events = installedProbeEvents("1.19.3")
    }
    events
  }
}

/** The shell refuses the install itself, which is the port's refusal rather than an exit code. */
private val refusingInstallEvents: () -> List<SpaceShellEvent> =
  { throw IllegalStateException("proot refused 'base'") }

/** A whole answer as one flow, which is what a fake answers with. */
private fun List<SpaceShellEvent>.emitted(): Flow<SpaceShellEvent> = flow { forEach { emit(it) } }

/**
 * Probe answers absent; an install emits two output lines then holds on [gate] before its exit -
 * long enough for a test to read the row mid-run.
 */
private fun streamingOrAbsent(gate: CompletableDeferred<Unit>): suspend (SpaceShellRun) -> Flow<SpaceShellEvent> =
  { run ->
    when (run.isProbe()) {
      true -> absentProbeEvents().emitted()
      false -> installStreamingUntil(gate)
    }
  }

/** The install's output, held at [gate] before its exit so a test can read the row mid-run. */
private fun installStreamingUntil(gate: CompletableDeferred<Unit>): Flow<SpaceShellEvent> = flow {
  emit(SpaceShellEvent.Output("fetching opencode 1.19.3"))
  emit(SpaceShellEvent.Output("fetch-seconds=8.1"))
  gate.await()
  emit(SpaceShellEvent.Finished(0))
}

/** A run that printed "done" and exited - the answer every other harness's probe gets here. */
private fun doneThenFinished(): Flow<SpaceShellEvent> = flow {
  emit(SpaceShellEvent.Output("done"))
  emit(SpaceShellEvent.Finished(0))
}

/**
 * The stale-probe race's answers: the first opencode probe hangs on [gate] so a test can release
 * its answer after the install's re-probe landed; every later opencode probe answers installed.
 */
private fun staleFirstProbe(gate: CompletableDeferred<Unit>): suspend (SpaceShellRun) -> Flow<SpaceShellEvent> {
  var opencodeProbes = 0
  return { run ->
    var events = doneThenFinished()
    when {
      run.script == opencodeProbeScript && ++opencodeProbes == 1 -> events = gatedAbsentProbe(gate)
      run.script == opencodeProbeScript -> events = installedProbeEvents("1.19.3").emitted()
      run.isProbe() -> events = absentProbeEvents().emitted()
    }
    events
  }
}

private fun gatedAbsentProbe(gate: CompletableDeferred<Unit>) = flow {
  gate.await()
  absentProbeEvents().forEach { emit(it) }
}

/**
 * Probes answer absent; installs never finish on their own - [onCancel] fires when the port's
 * collection is cancelled, which is how a test knows a dismiss reached the run.
 */
private fun hangingInstallEvents(onCancel: () -> Unit = {}): suspend (SpaceShellRun) -> List<SpaceShellEvent> = { run ->
  when (run.isProbe()) {
    true -> absentProbeEvents()
    false -> hungUntilCancelled(onCancel)
  }
}

/** The install's own collection, which only ends when its collector is cancelled. */
private suspend fun hungUntilCancelled(onCancel: () -> Unit): List<SpaceShellEvent> = try {
  awaitCancellation()
} finally {
  onCancel()
}

/**
 * A [SpaceShell] whose runs emit whatever [eventsFor] flows - able to hold mid-stream on a gate,
 * where [FakeSpaceShell] answers a whole list at once. Runs are recorded the same way.
 */
private class GatedSpaceShell : SpaceShell {
  val runs = mutableListOf<SpaceShellRun>()

  var eventsFor: suspend (SpaceShellRun) -> Flow<SpaceShellEvent> = {
    flow { emit(SpaceShellEvent.Finished(0)) }
  }

  override fun run(spaceId: String, script: String, timeout: Duration): Flow<SpaceShellEvent> = flow {
    val run = SpaceShellRun(spaceId, script, timeout)
    runs += run
    eventsFor(run).collect { emit(it) }
  }
}

/** Answers "shown-<id>" on a harness's first ask and "refetched-<id>" on every later one. */
private class FirstThenDifferentScripts : InstallScripts {
  private val asked = mutableSetOf<String>()

  override suspend fun installScript(entry: CatalogEntry): String {
    val first = asked.add(entry.id)
    return "shown-${entry.id}".takeIf { first } ?: "refetched-${entry.id}"
  }
}

/** Reads every script but [failFor]'s, whose ask throws the way a missing asset would. */
private class FailingInstallScripts(private val failFor: String) : InstallScripts {
  override suspend fun installScript(entry: CatalogEntry): String {
    if (entry.id == failFor) throw IllegalStateException("no install script for '${entry.id}'")
    return "script-${entry.id}"
  }
}
