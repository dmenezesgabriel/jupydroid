package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs

/**
 * The session, Space, kernelspec catalogue and running-session source [NotebookKernelPicker]
 * resolves the picker's groups from.
 *
 * ```
 * NotebookKernelPicker(
 *   uiState,
 *   NotebookKernelPickerContext(session, space, kernelSpecs, kernelSessions),
 *   scope,
 *   onShutdown,
 * )
 * ```
 */
class NotebookKernelPickerContext(
  val session: NotebookKernelSession,
  /** The entered Space, whose catalogue the dialog lists. */
  val space: Space,
  val kernelSpecs: KernelSpecs,
  val kernelSessions: KernelSessions,
)
