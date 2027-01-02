package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.port.KernelSession

/**
 * The three reports [NotebookKernelSession] makes back to the notebook that owns it.
 *
 * ```
 * NotebookKernelSessionCallbacks(onConnectedChanged = { connected -> ... })
 * ```
 */
class NotebookKernelSessionCallbacks(
  /**
   * Told whenever this notebook gains or loses a kernel, so the bar can say so - see
   * [com.jupydroid.app.ui.editor.kernelStatus].
   *
   * Reported from here rather than by each caller because this is the one object that sees every
   * arrival and every departure: an [NotebookKernelSession.open], a [NotebookKernelSession.forget],
   * and the drop [NotebookKernelSession.reopeningIfStale] makes when a server stopped by the idle
   * backstop refuses a session. A caller-by-caller report would miss that last one, which is
   * precisely the case where the notebook would go on claiming a kernel it has lost.
   */
  val onConnectedChanged: (Boolean) -> Unit = {},
  /**
   * `_updateSpec`'s trigger (`notebook/panel.ts:207`): told the session each time a kernel
   * binds - a connect, a [NotebookKernelSession.changeKernel], a
   * [NotebookKernelSession.rebindIfMatches] from another holder - so the document can write
   * `metadata.kernelspec`. It hangs on the open session's setter, because the rebind lands inside
   * this object where no caller could report it.
   */
  val onBound: (KernelSession) -> Unit = {},
  /**
   * `_pendingKernelName` (`sessioncontext.tsx:590-593`): told the display name of the kernel a
   * connect or `changeKernel({name})` just asked for, so the bar names what is *coming up* for
   * as long as the request is out - `kernelDisplayName` resolves the pending name through the
   * catalogue, not the kernel that is still there. Never fired for a `{id}` attach: the
   * reference sets the pending name only when the model carries one (`:938`).
   */
  val onPendingKernelName: (String) -> Unit = {},
)
