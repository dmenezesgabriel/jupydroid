package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.port.KernelGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Clock

/**
 * The run loop's session-side context: the state it writes, the gateway and session it runs
 * through, the scope it lives on, the app-wide run count and the clock.
 *
 * ```
 * NotebookCellRuns(NotebookCellRunContext(uiState, gateway, session, scope, activeCellRuns, clock), ...)
 * ```
 */
internal class NotebookCellRunContext(
  val uiState: MutableStateFlow<EditorUiState>,
  val kernelGateway: KernelGateway,
  /** Shared with [NotebookKernel]: which kernel this is, and how it gets another. */
  val session: NotebookKernelSession,
  val scope: CoroutineScope,
  /**
   * A run is counted here for as long as it lasts, opening the kernel included - see
   * [ActiveCellRuns] for why the kernel starting has to be part of it.
   */
  val activeCellRuns: ActiveCellRuns,
  /** Injected so a test can assert on a run's duration without waiting for one. */
  val clock: Clock,
)
