@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.SpaceShellRun
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.CatalogVersion
import com.jupydroid.app.domain.model.probeScript
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import org.junit.Rule
import kotlin.time.Duration

/**
 * What the three catalog-install suites share: the shell and the script reader the ViewModel is
 * built over, the row a test reads back, and the answers - probe, install, streaming and hung -
 * every case is written against.
 *
 * A base class rather than copied helpers because what is shared is stateful: the [FakeSpaceShell]
 * records the runs a test inspects, and the [FakeInstallScripts] answers with the bytes a row shows.
 */
open class CatalogInstallsFixture {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  internal val shell = FakeSpaceShell()
  internal val scripts = FakeInstallScripts()

  internal fun harness(id: String) = CHAT_HARNESS_CATALOG.first { it.id == id }

  internal fun CatalogInstallsViewModel.row(id: String) = uiState.value.rows.first { it.entry.id == id }

  /**
   * The events this run answers with: [probe]'s when it asks whether a harness is installed,
   * [install]'s when it runs the install - asked lazily, so an arm that throws or awaits runs only
   * for its own kind of run.
   */
  internal fun SpaceShellRun.answerWith(
    install: () -> List<SpaceShellEvent>,
    probe: List<SpaceShellEvent> = absentProbeEvents(),
  ): List<SpaceShellEvent> = when (isProbe()) {
    true -> probe
    false -> install()
  }

  /** The single run [entry]'s probe made, so a test can read the Space and the bound it asked for. */
  internal fun probeRunOf(shell: FakeSpaceShell, entry: CatalogEntry): SpaceShellRun {
    val runs = shell.runs
    return runs.single { it.script == entry.probeScript() }
  }

  /** opencode's probe finds an in-range version; every other harness of the catalog finds nothing. */
  internal fun catalogProbeEvents(run: SpaceShellRun): List<SpaceShellEvent> =
    when (run.script == opencodeProbeScript) {
      true -> installedProbeEvents("1.19.3")
      false -> absentProbeEvents()
    }
}

/** A probe run is the only one whose script carries the probe's own marker prefix. */
internal fun SpaceShellRun.isProbe() = script.contains("catalog-probe:")

internal val opencodeProbeScript = CHAT_HARNESS_CATALOG.first { it.id == "opencode" }.probeScript()

internal fun installedAnswer() = CatalogProbeState.Answered(CatalogPresence.Installed(CatalogVersion(1, 19, 3)))

internal fun absentProbeEvents() = listOf(
  SpaceShellEvent.Output("catalog-probe:absent"),
  SpaceShellEvent.Finished(0),
)

internal fun installedProbeEvents(version: String) = listOf(
  SpaceShellEvent.Output("catalog-probe:path=/usr/local/bin/opencode"),
  SpaceShellEvent.Output("opencode $version"),
  SpaceShellEvent.Output("catalog-probe:version-rc=0"),
  SpaceShellEvent.Finished(0),
)

internal fun cleanInstallEvents() = listOf(
  SpaceShellEvent.Output("installing"),
  SpaceShellEvent.Finished(0),
)

internal fun failedInstallEvents() = listOf(
  SpaceShellEvent.Output("npm ERR! code 1"),
  SpaceShellEvent.Output("npm ERR! Log files were not written"),
  SpaceShellEvent.Finished(3),
)

/** The first opencode probe answers absent, every later one installed - the shape a re-probe sees. */
internal fun reprobeAnswersInstalled(): suspend (SpaceShellRun) -> List<SpaceShellEvent> {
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
internal val refusingInstallEvents: () -> List<SpaceShellEvent> =
  { throw IllegalStateException("proot refused 'base'") }

/** A whole answer as one flow, which is what a fake answers with. */
internal fun List<SpaceShellEvent>.emitted(): Flow<SpaceShellEvent> = flow { forEach { emit(it) } }

/**
 * Probe answers absent; an install emits two output lines then holds on [gate] before its exit -
 * long enough for a test to read the row mid-run.
 */
internal fun streamingOrAbsent(gate: CompletableDeferred<Unit>): suspend (SpaceShellRun) -> Flow<SpaceShellEvent> =
  { run ->
    when (run.isProbe()) {
      true -> absentProbeEvents().emitted()
      false -> installStreamingUntil(gate)
    }
  }

/** The install's output, held at [gate] before its exit so a test can read the row mid-run. */
internal fun installStreamingUntil(gate: CompletableDeferred<Unit>): Flow<SpaceShellEvent> = flow {
  emit(SpaceShellEvent.Output("fetching opencode 1.19.3"))
  emit(SpaceShellEvent.Output("fetch-seconds=8.1"))
  gate.await()
  emit(SpaceShellEvent.Finished(0))
}

/** A run that printed "done" and exited - the answer every other harness's probe gets here. */
internal fun doneThenFinished(): Flow<SpaceShellEvent> = flow {
  emit(SpaceShellEvent.Output("done"))
  emit(SpaceShellEvent.Finished(0))
}

/**
 * The stale-probe race's answers: the first opencode probe hangs on [gate] so a test can release
 * its answer after the install's re-probe landed; every later opencode probe answers installed.
 */
internal fun staleFirstProbe(gate: CompletableDeferred<Unit>): suspend (SpaceShellRun) -> Flow<SpaceShellEvent> {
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

internal fun gatedAbsentProbe(gate: CompletableDeferred<Unit>) = flow {
  gate.await()
  absentProbeEvents().forEach { emit(it) }
}

/**
 * Probes answer absent; installs never finish on their own - [onCancel] fires when the port's
 * collection is cancelled, which is how a test knows a dismiss reached the run.
 */
internal fun hangingInstallEvents(onCancel: () -> Unit = {}): suspend (SpaceShellRun) -> List<SpaceShellEvent> =
  { run ->
    when (run.isProbe()) {
      true -> absentProbeEvents()
      false -> hungUntilCancelled(onCancel)
    }
  }

/** The install's own collection, which only ends when its collector is cancelled. */
internal suspend fun hungUntilCancelled(onCancel: () -> Unit): List<SpaceShellEvent> = try {
  awaitCancellation()
} finally {
  onCancel()
}

/**
 * A [SpaceShell] whose runs emit whatever [eventsFor] flows - able to hold mid-stream on a gate,
 * where [FakeSpaceShell] answers a whole list at once. Runs are recorded the same way.
 */
internal class GatedSpaceShell : SpaceShell {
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
internal class FirstThenDifferentScripts : InstallScripts {
  private val asked = mutableSetOf<String>()

  override suspend fun installScript(entry: CatalogEntry): String {
    val first = asked.add(entry.id)
    return "shown-${entry.id}".takeIf { first } ?: "refetched-${entry.id}"
  }
}

/** Reads every script but [failFor]'s, whose ask throws the way a missing asset would. */
internal class FailingInstallScripts(private val failFor: String) : InstallScripts {
  override suspend fun installScript(entry: CatalogEntry): String {
    if (entry.id == failFor) throw IllegalStateException("no install script for '${entry.id}'")
    return "script-${entry.id}"
  }
}
