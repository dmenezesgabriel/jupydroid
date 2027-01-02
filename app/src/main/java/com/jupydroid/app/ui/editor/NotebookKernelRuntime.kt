package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.ActiveCellRuns
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.Clock

/**
 * The notebook-side runtime [NotebookKernel] drives: the state it updates, the scope its
 * collectors outlive, the app-wide run count, the document bindings a screen can replace, the
 * debugger its runs arm and the clock they measure.
 *
 * ```
 * NotebookKernelRuntime(uiState, applicationScope, activeCellRuns, bindings, debugger)
 * ```
 */
internal class NotebookKernelRuntime(
  val uiState: MutableStateFlow<EditorUiState>,
  /**
   * The scope the kernel's collectors hang their context off - `applicationScope` from the
   * document, because a run's collection must be able to outlive the screen that started it.
   * What actually ends them is [NotebookKernel.close]; this scope's own job is deliberately *not*
   * the parent, so a test's `runTest` is not made to wait on collectors that never complete.
   */
  val scope: CoroutineScope,
  /**
   * A run is counted here for as long as it lasts, opening the kernel included - see
   * [ActiveCellRuns] for why the kernel starting has to be part of it.
   */
  val activeCellRuns: ActiveCellRuns,
  /**
   * The document-half answers this kernel asks of the screen that owns it - swapped when a
   * reopening editor takes a retained run over; see [NotebookKernelBindings].
   */
  val bindings: NotebookKernelBindings,
  /** Arms a cell's breakpoints before it runs, and reports where the kernel stops; see [NotebookCellRuns]. */
  val debugger: NotebookDebugger,
  /** Injected so a test can assert on a run's duration without waiting for one. */
  val clock: Clock = Clock.systemUTC(),
)
