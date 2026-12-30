package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.import.SharedNotebook
import kotlinx.coroutines.CoroutineScope

/**
 * A VIEW intent that has arrived, and everything landing it needs - as one value.
 *
 * `ImportedNotebookEffect` was told four things about the landing: the request itself ([ImportRequest]),
 * the container that lands it, the stack it lands on and the shell's own opener. They travel as this
 * value, which is also the act: [land].
 *
 * **One holder of values and acts, where the notebook and plain-file screens take two.** ADR-0245
 * refuses a holder of acts because one makes equal values unequal; ADR-0246 allows it where the
 * builder already holds every act, and `MainNavigation` does. A screen could compare unequal and
 * lose a skip for it, and an effect emits nothing to skip: its only observable is the key of its
 * `LaunchedEffect`, which is [sharedNotebook], so a value rebuilt at every recomposition costs
 * nothing and buys no claim (ADR-0241).
 *
 * ```
 * ImportedNotebookEffect(NotebookLanding(importRequest, appContainer, backStack, openDocument))
 * ```
 */
data class NotebookLanding(
  val request: ImportRequest,
  val appContainer: AppContainer,
  val backStack: MutableList<NavKey>,
  /** Opens what landed - the shell's own opener, which this value does not know the shape of. */
  val openDocument: (String) -> Unit,
) {
  /**
   * The key the effect launches on: the notebook to land, or null when nothing has been shared. A
   * settled request is a value of its own and a second import in the same process is not swallowed.
   */
  val sharedNotebook: SharedNotebook?
    get() = request.shared

  /**
   * Lands [sharedNotebook]: imports it into the Space it belongs to, opens what it landed as, and
   * settles the request - reporting a refusal on the request's reports through [reportScope].
   *
   * ```
   * LaunchedEffect(landing.sharedNotebook) { landing.land(reportScope) }
   * ```
   */
  suspend fun land(reportScope: CoroutineScope) {
    val shared = sharedNotebook ?: return
    val reports = request.reports
    backStack.importSharedNotebook(
      shared,
      appContainer,
      openDocument,
      request.onConsumed,
      reports.showLater(reportScope),
    )
  }
}
