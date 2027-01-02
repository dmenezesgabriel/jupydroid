package com.jupydroid.app.ui.editor

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Everything a screen hands to [NotebookExecutions.retain] when a run outlives it: which document
 * the run belongs to, its kernel and debugger, the state flow it keeps writing, the scope its
 * teardown launches on, and the detached file follow it cancels on drain.
 *
 * ```
 * executions.retain(NotebookExecutionHandoff(key, kernel, debugger, uiState, scope, followJob))
 * ```
 */
class NotebookExecutionHandoff(
  val key: NotebookExecutionKey,
  val kernel: NotebookKernel,
  val debugger: NotebookDebugger,
  val uiState: MutableStateFlow<EditorUiState>,
  val scope: CoroutineScope,
  val followJob: Job?,
)
