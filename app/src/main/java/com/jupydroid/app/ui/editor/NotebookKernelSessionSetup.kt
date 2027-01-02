package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.domain.port.KernelPreference
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.SessionType

/**
 * The catalogue and session facts [NotebookKernelSession] starts with.
 *
 * ```
 * NotebookKernelSessionSetup(kernelSpecs = kernelSpecs, sessionType = SessionType.CONSOLE)
 * ```
 */
class NotebookKernelSessionSetup(
  /**
   * The catalogue a persisted preference is resolved through - `Private.getDefaultKernel`'s
   * `specs` (`sessioncontext.tsx:1927-1964`). A preference that resolves to nothing there is
   * owed to the picker, never POSTed at a server that would only 501 it.
   */
  val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
  /**
   * A session this notebook did not open but already has - a Console sharing the same document's
   * kernel. Given here rather than assigned after construction so [NotebookKernelSessionCallbacks.onConnectedChanged]
   * still fires for it: an open's "arrived" report lives on the opened session's setter, and the
   * only way in that reaches the setter is an assignment, which a property initializer is not.
   *
   * `console:inject`'s own contract is the precedent (`console-extension/src/index.ts:1294-1337`):
   * find the session already tracked for a path and run in it, never call `connect` a second time.
   * [NotebookKernelSession.open] already returns the opened session without connecting once it is
   * non-null, so handing this in is the whole of what sharing takes - nothing downstream needs to
   * know a session arrived this way.
   */
  val attachedTo: KernelSession? = null,
  /**
   * `SessionContext.IOptions.type` (`sessioncontext.tsx`): what the session declares itself on
   * `POST api/sessions` when it *does* connect. Null leaves the document rule - a notebook's
   * path answers `notebook` for it - while a console declares [SessionType.CONSOLE] over a
   * `console-<count>-<uuid>` path that would derive `file`, the same write `ConsolePanel`'s own
   * `type: 'console'` makes (`packages/console/src/panel.ts:71`).
   */
  val sessionType: SessionType? = null,
  /**
   * `kernelPreference` (`SessionContext.IOptions`, `sessioncontext.tsx`): the kernelspec the
   * notebook was saved with, resolved through [kernelSpecs] on the *first* connect - a null asks
   * for the server's default. Kept in step with the kernel the session is actually bound to, so
   * a stale reconnect re-asks for what the notebook is running now, not what it once ran.
   */
  val kernelPreference: KernelPreference? = null,
)
