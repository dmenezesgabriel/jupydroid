package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelSessions
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeWheelIndex
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.LanguageServerPort

/**
 * The kernel's services: the gateway and Space it talks to, the kernelspec catalogue and session
 * events, its language server, and the pip-install note a run may earn.
 *
 * ```
 * NotebookKernelServices(kernelGateway, space, kernelSpecs, kernelSessions, languageServer, explanation)
 * ```
 */
internal class NotebookKernelServices(
  val kernelGateway: KernelGateway,
  /** The entered Space - whose server runs this notebook's kernel and whose catalogue it resolves. */
  val space: Space,
  /**
   * The Space's kernelspec catalogue - what a persisted preference is resolved against before it
   * reaches the wire, and what a bound kernel's `display_name`/`language` are read from for the
   * `_updateSpec` write.
   */
  val kernelSpecs: KernelSpecs = FakeKernelSpecs(),
  /**
   * Where "the session ended elsewhere" arrives - `SessionContext`'s `session.disposed`
   * subscription (`packages/apputils/src/sessioncontext.tsx`), which is what lands this
   * notebook on No Kernel when the Running panel shuts its session down.
   */
  val kernelSessions: KernelSessions = FakeKernelSessions(),
  /**
   * The Space's language server - the completion source, asked before the kernel and lazily
   * spawned by the port on the first ask. Faked where no Space can run, as [kernelGateway] is.
   */
  val languageServer: LanguageServerPort = FakeLanguageServerPort(),
  /**
   * The note a run earns when pip found no distribution and PyPI confirms this Space's platform is
   * why - null where nothing is to be said; see [NotebookCellRuns].
   */
  val explanation: PipInstallExplanation = PipInstallExplanation(FakeWheelIndex()),
)
