package com.jupydroid.app.ui.spaces

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/**
 * The read's bound: a file listing a handful of names, in a Space whose shell is already being
 * prepared for the catalog probes beside it.
 */
internal val PENDING_RESTORE_TIMEOUT: Duration = 1.minutes

/**
 * What a Space's update still has to re-add: the names its own record holds, or why the record
 * could not be read. Empty is the ordinary state - nothing pending, nothing drawn.
 */
data class PendingRestoreState(val names: List<String> = emptyList(), val failure: String? = null)

/**
 * The packages an image replacement recorded and a start has not re-added yet, read out of the
 * Space's own record when its Settings opens (`app/src/main/java/com/jupydroid/app/data/space/
 * ApkWorldRecord.kt`).
 *
 * It is a **record, not a progress bar**: Settings opens only on a stopped Space
 * ([SpacesViewModel.openSpaceSettings]), so what a person can be told while the update's restore
 * has not finished is exactly what is still owed - an offline update keeps the list and retries it
 * at the next start (ADR-0231). Nothing is drawn when the list is empty.
 *
 * ```
 * PendingRestoreViewModel(appContainer.spaceShell).open(space.id)
 * ```
 */
class PendingRestoreViewModel(private val spaceShell: SpaceShell) : ViewModel() {
  private val _uiState = MutableStateFlow(PendingRestoreState())
  val uiState: StateFlow<PendingRestoreState> = _uiState.asStateFlow()

  private var readJob: Job? = null

  /**
   * Reads [spaceId]'s record, cancelling any earlier read - its answer would describe another
   * Space's disk. Every open starts from empty, so a record that was cleared while the dialog was
   * closed is not drawn from the last answer.
   */
  fun open(spaceId: String) {
    readJob?.cancel()
    readJob = viewModelScope.launch { readRecord(spaceId) }
  }

  /** The dialog's dismiss: the record is read again at the next open, so nothing is kept. */
  fun dismiss() {
    readJob?.cancel()
    _uiState.value = PendingRestoreState()
  }

  /** One bounded run of [pendingRestoreScript]; a refusal stays on the state rather than crashing. */
  // A port refusal's type is the adapter's to choose; the state reports whatever it threw.
  @Suppress("TooGenericExceptionCaught")
  private suspend fun readRecord(spaceId: String) {
    _uiState.value = PendingRestoreState()
    try {
      val script = pendingRestoreScript()
      val events = spaceShell.run(spaceId, script, PENDING_RESTORE_TIMEOUT)
      val outputs = events.filterIsInstance<SpaceShellEvent.Output>()
      val printed = outputs.map { it.line }
      _uiState.value = PendingRestoreState(names = namesIn(printed.toList()))
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      _uiState.value = PendingRestoreState(failure = failure.message ?: failure.toString())
    }
  }

  /**
   * The names the script marked, in the order it printed them (the record is written sorted).
   *
   * Only a marked line is a name: a shell that did not answer echoes the script itself, and drawing
   * its `#!/bin/sh` or its `record=` line as a package would be a lie - the same rule
   * `catalog-probe:` gives the catalog probes (`presenceFromProbe`).
   */
  private fun namesIn(lines: List<String>): List<String> {
    val marked = lines.filter { it.startsWith(PENDING_RESTORE_MARK) }
    val names = marked.map { it.removePrefix(PENDING_RESTORE_MARK) }
    return names.filter(String::isNotEmpty)
  }
}

/**
 * The Space's own record of what an image replacement still has to re-add, one marked line per
 * name and nothing when nothing is pending. Under proot the Space is `/`, so the record's path is
 * the one [com.jupydroid.app.data.space.ApkWorldRecord] writes.
 *
 * ```
 * PendingRestoreViewModel(shell).open("base")   // runs this in the Space, bounded
 * ```
 */
internal fun pendingRestoreScript(): String = """
  #!/bin/sh
  record=/.jupydroid/apk-restore-pending
  [ -f "${'$'}record" ] || exit 0
  while read -r name; do
    echo "$PENDING_RESTORE_MARK${'$'}name"
  done < "${'$'}record"
""".trimIndent()

/** The script's own line prefix, in the shape `catalog-probe:` gives the catalog probes. */
internal const val PENDING_RESTORE_MARK = "pending-restore:"
