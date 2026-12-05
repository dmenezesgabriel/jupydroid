package com.jupydroid.app.ui.spaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.presenceFromProbe
import com.jupydroid.app.domain.model.probeScript
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The probe bound: the script bounds `--version` itself at 15 s, so a minute covers a Space that
 * cannot answer at all and still fails fast.
 */
internal val CATALOG_PROBE_TIMEOUT: Duration = 1.minutes

/**
 * The install bound: the cold installs `ChatHarnessInstallProbeDeviceTest`
 * (`app/src/androidTest/java/com/jupydroid/app/data/space/ChatHarnessInstallProbeDeviceTest.kt`)
 * measured on the tablet took ~49 s at worst, so the five minutes
 * `app/src/main/java/com/jupydroid/app/data/space/SpaceStartupScript.kt` gives a startup script is
 * kept - a measured install fits it several times over.
 */
internal val CATALOG_INSTALL_TIMEOUT: Duration = 5.minutes

/** What a catalog's installs section draws: one row per entry of the catalog given at construction. */
data class CatalogInstallsState(val rows: List<CatalogRowState>) {
  /** [entryId]'s row replaced by [change], every other row left as it was. */
  fun withEntry(entryId: String, change: (CatalogRowState) -> CatalogRowState): CatalogInstallsState =
    copy(rows = rows.map { row -> row.replacedIf(entryId, change) })

  /** Every running install reads idle again - a dismiss ended the runs it cancelled. */
  fun withRunningInstallsCleared(): CatalogInstallsState =
    copy(rows = rows.map { row -> row.withRunningInstallCleared() })
}

/** [change] applied to the row [entryId] names, every other row returned as it stood. */
private fun CatalogRowState.replacedIf(
  entryId: String,
  change: (CatalogRowState) -> CatalogRowState,
): CatalogRowState {
  if (!isFor(entryId)) return this
  return change(this)
}

private fun CatalogRowState.isFor(entryId: String): Boolean = entry.id == entryId

private fun CatalogRowState.withRunningInstallCleared(): CatalogRowState {
  if (install !is CatalogInstallState.Running) return this
  return copy(install = CatalogInstallState.Idle)
}

/** One entry's row: what the probe last answered, where its install stands, and its script's bytes. */
data class CatalogRowState(
  val entry: CatalogEntry,
  val probe: CatalogProbeState = CatalogProbeState.Probing,
  val install: CatalogInstallState = CatalogInstallState.Idle,
  val script: CatalogScriptState = CatalogScriptState.Loading,
)

/** What an entry's probe said about the Space - or why it could not say. */
sealed interface CatalogProbeState {
  /** The probe is still running, or none has been asked yet. */
  data object Probing : CatalogProbeState

  /** The probe answered; [presence] is the consumer's own verdict on it. */
  data class Answered(val presence: CatalogPresence) : CatalogProbeState

  /** The run threw, or ended without the probe's markers - [message] says which, in the port's words. */
  data class Failed(val message: String) : CatalogProbeState
}

/** The install script's bytes for the expander: still being read, the text, or why it could not be. */
sealed interface CatalogScriptState {
  /** [InstallScripts.installScript] has not answered yet. */
  data object Loading : CatalogScriptState

  /** The script's exact bytes - what the expander shows and what an install runs. */
  data class Ready(val text: String) : CatalogScriptState

  /** The port refused or threw; [message] says why, in the port's words. */
  data class Failed(val message: String) : CatalogScriptState

  /** The entry is not [CatalogEntry.installable] - the image already ships it, so no script exists. */
  data object NotOffered : CatalogScriptState
}

/** Where one entry's install stands. */
sealed interface CatalogInstallState {
  /** Nothing is installing; the row offers Install (or reports the probe's answer). */
  data object Idle : CatalogInstallState

  /** The script is running; [lines] is its output so far, oldest first. */
  data class Running(val lines: List<String>) : CatalogInstallState

  /** The script exited [exitCode]; [excerpt] is the tail of what it printed. */
  data class Failed(val exitCode: Int, val excerpt: String) : CatalogInstallState

  /** The run never produced an exit - the port refused or the flow died; [message] says why. */
  data class Refused(val message: String) : CatalogInstallState
}

/**
 * One catalog's asks of [SpaceShell] and [InstallScripts]: load every installable entry's script
 * and probe every entry in a stopped Space's shell when its Settings opens, and run one entry's
 * install at a time with its output streamed into the row. One instance per catalog - the harnesses
 * and the shells each get theirs, since each section's rows are that catalog's own entries.
 *
 * **"Installed" is a live probe, never stored state** - the consumer's own `command -v` +
 * `--version` question re-asked on every [open] and again after each clean install, so a rootfs
 * upgrade that deletes the binary re-offers the install by itself.
 *
 * **An install is per entry and cancellable**: [dismiss] ends every run in flight, and the
 * scripts are idempotent, so a re-run resumes where the last stopped. An entry that is not
 * [CatalogEntry.installable] is never offered one: the image already ships it.
 *
 * ```
 * CatalogInstallsViewModel(appContainer.spaceShell, appContainer.installScripts, catalog).open(space.id)
 * ```
 */
class CatalogInstallsViewModel(
  private val spaceShell: SpaceShell,
  private val installScripts: InstallScripts,
  private val catalog: List<CatalogEntry>,
) : ViewModel() {
  private val _uiState = MutableStateFlow(CatalogInstallsState(catalog.map { CatalogRowState(it) }))
  val uiState: StateFlow<CatalogInstallsState> = _uiState.asStateFlow()

  private var spaceId: String? = null
  private val probeJobs = mutableMapOf<String, Job>()
  private val installJobs = mutableMapOf<String, Job>()

  /**
   * Loads every installable entry's script and probes every entry in [spaceId]'s shell - the
   * section's "on open". Any probe, script read or install still in flight is cancelled first:
   * its answer would describe another Space's disk.
   */
  fun open(spaceId: String) {
    this.spaceId = spaceId
    cancelJobs()
    _uiState.value = CatalogInstallsState(catalog.map { CatalogRowState(it) })
    catalog.forEach { entry ->
      probeJobs[entry.id] = viewModelScope.launch {
        loadScript(entry)
        probeEntry(spaceId, entry)
      }
    }
  }

  /**
   * Runs [entry]'s install script in the opened Space, streaming its output into the row. A
   * second call while that entry's install runs is refused; a probe still in flight for it is
   * cancelled, since its answer would predate the install. Before [open] there is no Space, so a
   * stray call does nothing; a non-installable entry offers no install at all.
   */
  fun install(entry: CatalogEntry) {
    if (!entry.installable || installJobs[entry.id]?.isActive == true) return
    val id = spaceId ?: return
    probeJobs[entry.id]?.cancel()
    installJobs[entry.id] = viewModelScope.launch { runInstall(id, entry) }
  }

  /**
   * Cancels every probe and install in flight - the dialog's dismiss. A cancelled install reads
   * idle again; the port's contract ends the Space-side run with the collection.
   */
  fun dismiss() {
    cancelJobs()
    _uiState.update { it.withRunningInstallsCleared() }
  }

  /**
   * Fetches [entry]'s install script for the expander - nothing to fetch when the image already
   * ships the entry. Its own failure stays on the row's script state - a script that cannot be
   * read says nothing about whether the Space answers a probe, so the probe still runs.
   */
  // A port refusal's type is the adapter's to choose; the row reports whatever it threw.
  @Suppress("TooGenericExceptionCaught")
  private suspend fun loadScript(entry: CatalogEntry) {
    if (!entry.installable) {
      updateRow(entry.id) { it.copy(script = CatalogScriptState.NotOffered) }
      return
    }
    try {
      val script = CatalogScriptState.Ready(installScripts.installScript(entry))
      updateRow(entry.id) { it.copy(script = script) }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      val message = failure.message ?: failure.toString()
      updateRow(entry.id) { it.copy(script = CatalogScriptState.Failed(message)) }
    }
  }

  /** Asks the consumer's own question once: `command -v` plus `--version`, parsed by [presenceFromProbe]. */
  // A port refusal's type is the adapter's to choose; the row reports whatever it threw.
  @Suppress("TooGenericExceptionCaught")
  private suspend fun probeEntry(spaceId: String, entry: CatalogEntry) {
    updateRow(entry.id) { it.copy(probe = CatalogProbeState.Probing) }
    try {
      // The terminal Finished event is not a line and is dropped by the filter.
      val lines = spaceShell.run(spaceId, entry.probeScript(), CATALOG_PROBE_TIMEOUT)
        .filterIsInstance<SpaceShellEvent.Output>()
        .map { it.line }
        .toList()
      val presence = entry.presenceFromProbe(lines)
      val answer = presence?.let(CatalogProbeState::Answered) ?: CatalogProbeState.Failed(PROBE_NO_ANSWER)
      updateRow(entry.id) { it.copy(probe = answer) }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      updateRow(entry.id) { it.copy(probe = CatalogProbeState.Failed(failure.message ?: failure.toString())) }
    }
  }

  /** One install's whole life: fetch the script, stream it, settle by its exit status. */
  // A port refusal's type is the adapter's to choose; the row reports whatever it threw.
  @Suppress("TooGenericExceptionCaught")
  private suspend fun runInstall(spaceId: String, entry: CatalogEntry) {
    try {
      installAndSettle(spaceId, entry)
    } catch (cancelled: CancellationException) {
      updateRow(entry.id) { it.copy(install = CatalogInstallState.Idle) }
      throw cancelled
    } catch (failure: Exception) {
      updateRow(entry.id) { it.copy(install = CatalogInstallState.Refused(failure.message ?: failure.toString())) }
    }
  }

  /** The happy path of [runInstall]: exit 0 re-probes, anything else keeps the output's tail. */
  private suspend fun installAndSettle(spaceId: String, entry: CatalogEntry) {
    val script = shownScriptOf(entry) ?: installScripts.installScript(entry)
    updateRow(entry.id) { it.copy(install = CatalogInstallState.Running(emptyList())) }
    val (exitCode, lines) = collectInstall(spaceId, entry.id, script)
    if (exitCode != EXIT_OK) {
      // The failure's tail, the same 2000 characters a failed start's log keeps - `LOG_EXCERPT`
      // in `app/src/main/java/com/jupydroid/app/data/space/SpaceStartupScript.kt`.
      val excerpt = lines.joinToString("\n").takeLast(INSTALL_EXCERPT_CHARS)
      updateRow(entry.id) { it.copy(install = CatalogInstallState.Failed(exitCode, excerpt)) }
      return
    }
    updateRow(entry.id) { it.copy(install = CatalogInstallState.Idle) }
    probeEntry(spaceId, entry)
  }

  /**
   * The bytes the expander shows, when they already landed - the run is those, not a second ask
   * of the port, so "the bytes shown are the bytes run" is the same string, not a coincidence.
   */
  private fun shownScriptOf(entry: CatalogEntry): String? =
    (_uiState.value.rows.firstOrNull { it.entry.id == entry.id }?.script as? CatalogScriptState.Ready)?.text

  /** Streams the run's output into the row line by line; returns its exit code and everything it said. */
  private suspend fun collectInstall(spaceId: String, entryId: String, script: String): Pair<Int, List<String>> {
    val lines = mutableListOf<String>()
    var exitCode: Int? = null
    val events = spaceShell.run(spaceId, script, CATALOG_INSTALL_TIMEOUT)
    events.collect { event ->
      when (event) {
        is SpaceShellEvent.Output -> {
          lines += event.line
          _uiState.showInstallProgress(entryId, lines)
        }
        is SpaceShellEvent.Finished -> exitCode = event.exitCode
      }
    }
    val finished = exitCode ?: error("SpaceShell.run ended without Finished; expected Output* then one Finished")
    return finished to lines
  }

  private fun updateRow(entryId: String, change: (CatalogRowState) -> CatalogRowState) {
    _uiState.update { it.withEntry(entryId, change) }
  }

  private fun cancelJobs() {
    (probeJobs.values + installJobs.values).toList().forEach { it.cancel() }
  }

  private companion object {
    const val EXIT_OK = 0
    const val INSTALL_EXCERPT_CHARS = 2000
    const val PROBE_NO_ANSWER = "the probe did not answer; expected catalog-probe: markers then version-rc="
  }
}

/** The row reads the output the run has printed so far, oldest first. */
private fun MutableStateFlow<CatalogInstallsState>.showInstallProgress(entryId: String, lines: List<String>) {
  update { state ->
    state.withEntry(entryId) { row -> row.copy(install = CatalogInstallState.Running(lines.toList())) }
  }
}
