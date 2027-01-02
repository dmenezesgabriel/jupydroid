package com.jupydroid.app

import androidx.compose.material3.SnackbarHostState
import com.jupydroid.app.import.SharedNotebook

/**
 * A VIEW intent that has arrived, the act that settles it, and where a refusal is reported - as one
 * value.
 *
 * `MainNavigation` took these three as separate parameters, and [NotebookLanding] took them a second
 * time. They travel together now, so the shell names one value and the landing reads it through one
 * link.
 *
 * ```
 * MainNavigation(appContainer, ImportRequest(sharedNotebook, { sharedNotebook = null }, importReports))
 * ```
 */
data class ImportRequest(
  /** The notebook to land, or null when nothing has been shared. */
  val shared: SharedNotebook?,
  /**
   * Settles the request, whether the import landed or was refused, so the intent is not replayed on
   * the next composition.
   */
  val onConsumed: () -> Unit,
  /**
   * Where a refusal is reported. The effect shows each message on its own scope rather than holding
   * the landing open for a snackbar's lifetime, because a snackbar suspends until it is dismissed.
   */
  val reports: SnackbarHostState,
) {
  companion object {
    /** The request of a shell that was given no intent: nothing shared, so nothing lands. */
    fun nothingShared(): ImportRequest = ImportRequest(shared = null, onConsumed = {}, reports = SnackbarHostState())
  }
}
