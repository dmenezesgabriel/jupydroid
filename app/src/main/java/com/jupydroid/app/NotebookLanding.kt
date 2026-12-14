package com.jupydroid.app

import androidx.compose.material3.SnackbarHostState
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.import.SharedNotebook
import kotlinx.coroutines.CoroutineScope

/**
 * A VIEW intent that has arrived, and everything landing it needs - as one value.
 *
 * `ImportedNotebookEffect` was told six things: the notebook that was shared, the container that
 * lands it, the stack it lands on, the two acts that finish it and the snackbar a refusal is
 * reported through. They travel as this value, which is also the act: [land].
 *
 * **One holder of values and acts, where the notebook and plain-file screens take two.** ADR-0239
 * refuses a holder of acts because one makes equal values unequal; ADR-0240 allows it where the
 * builder already holds every act, and `MainNavigation` does. A screen could compare unequal and
 * lose a skip for it, and an effect emits nothing to skip: its only observable is the key of its
 * `LaunchedEffect`, which is [sharedNotebook], so a value rebuilt at every recomposition costs
 * nothing and buys no claim (ADR-0241).
 *
 * ```
 * ImportedNotebookEffect(
 *   NotebookLanding(sharedNotebook, appContainer, backStack, openDocument, onImportConsumed, reports),
 * )
 * ```
 */
data class NotebookLanding(
  /**
   * The notebook to land, or null when nothing has been shared - the effect launches on this, so a
   * settled request is a value of its own and a second import in the same process is not swallowed.
   */
  val sharedNotebook: SharedNotebook?,
  val appContainer: AppContainer,
  val backStack: MutableList<NavKey>,
  /** Opens what landed - the shell's own opener, which this value does not know the shape of. */
  val openDocument: (String) -> Unit,
  /**
   * Settles the request - called whether the import landed or was refused, so the intent is not
   * replayed on the next composition.
   */
  val onImportConsumed: () -> Unit,
  /**
   * Where a refusal is reported. The effect shows each message on [reportScope] rather than holding
   * the landing open for a snackbar's lifetime, because a snackbar suspends until it is dismissed.
   */
  val importReports: SnackbarHostState,
) {
  /**
   * Lands [sharedNotebook]: imports it into the Space it belongs to, opens what it landed as, and
   * settles the request - reporting a refusal on [importReports] through [reportScope].
   *
   * ```
   * LaunchedEffect(landing.sharedNotebook) { landing.land(reportScope) }
   * ```
   */
  suspend fun land(reportScope: CoroutineScope) {
    val shared = sharedNotebook ?: return
    backStack.importSharedNotebook(
      shared,
      appContainer,
      openDocument,
      onImportConsumed,
      importReports.showLater(reportScope),
    )
  }
}
