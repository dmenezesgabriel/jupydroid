package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelChoice
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelPickRequiredException
import com.jupydroid.app.domain.port.KernelPreference
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.KernelSpecModels
import com.jupydroid.app.domain.port.StaleKernelSessionException
import java.util.concurrent.atomic.AtomicReference

/**
 * The session a notebook holds: the one it has, and the one it gets when that server is gone.
 *
 * Split out of [NotebookKernel] for the reason that class was split out of `EditorViewModel` -
 * detekt counted the functions and the answer is the object that wants to exist. There is one
 * because the app stops its own server when it is left alone, so "which session is this notebook
 * on" stopped being a field and became a question with an answer that can change underfoot.
 *
 * ```
 * val session = NotebookKernelSession(gateway, BASE_SPACE) { uiState.value.notebookId }
 * session.reopeningIfStale { open -> gateway.execute(open, cell.id, cell.source) }
 * ```
 */
class NotebookKernelSession(
  private val kernelGateway: KernelGateway,
  private val space: Space,
  callbacks: NotebookKernelSessionCallbacks = NotebookKernelSessionCallbacks(),
  setup: NotebookKernelSessionSetup = NotebookKernelSessionSetup(),
  /**
   * Read when a session is opened rather than captured, because the notebook's id *is* its path
   * and a rename moves it.
   */
  private val documentPath: () -> String,
) {
  private val kernelSpecs = setup.kernelSpecs
  private val onConnectedChanged = callbacks.onConnectedChanged
  private val onBound = callbacks.onBound
  private val onPendingKernelName = callbacks.onPendingKernelName
  private val sessionType = setup.sessionType

  /**
   * @see kernelPreference - mutable because a kernel *change* is what updates it. Atomic because
   * the rebound/ended collectors run on `kernelScope` while the screen reads and seeds it on main
   * (ADR-0185).
   */
  private val preferredKernel = AtomicReference<KernelPreference?>(setup.kernelPreference)

  /** The preference as it stands - bound kernel once one binds, seeded one before that. */
  var kernelPreference: KernelPreference?
    get() = preferredKernel.get()
    set(value) {
      preferredKernel.set(value)
    }

  /**
   * The open session, or null when this notebook has never asked for a kernel.
   *
   * [openedSession] is written on the screen's thread and on `kernelScope` - a run's stale
   * refusal and the ended/rebound collectors land on the latter - so it is published atomically
   * (ADR-0185). Every write goes through [publish] or [forget], which is what reports it, so no
   * path through this class can change the answer without saying so.
   */
  val opened: KernelSession? get() = openedSession.get()

  private val openedSession = AtomicReference<KernelSession?>(null)

  init {
    val attached = setup.attachedTo
    if (attached != null) publish(attached)
  }

  /**
   * The notebook's own path goes to the kernel, because that is what gives the kernel a working
   * directory - so a cell writing `data.csv` writes it beside the notebook, which is the whole
   * point of the workspace being the kernel's `HOME`. The kernel keeps the directory it
   * started in if the file is later renamed - a process's cwd is fixed once it is running - which
   * is what happens in the reference too, where a rename retitles the session and leaves the
   * running kernel where it was.
   */
  suspend fun open(): KernelSession {
    opened?.let { return it }
    val catalogue = kernelSpecs.specs(space)
    val choice = resolve(preferredKernel.get(), catalogue)
    reportPending((choice as? KernelChoice.Spec)?.name ?: catalogue.default, catalogue)
    val connected = kernelGateway.connect(space, documentPath(), choice, sessionType)
    publish(connected)
    return connected
  }

  /**
   * `Private.getDefaultKernel` applied to the preference (`sessioncontext.tsx:1927-1964`): the
   * kernelspec name the catalogue resolves it to, as a [KernelChoice.Spec]. **The preference is
   * never sent raw** - a kernelspec the Space no longer has would be a 501
   * (`start_kernel_for_session`, `services/sessions/handlers.py`), so it answers
   * [KernelPickRequiredException] instead, which is `startKernel` returning needsSelection: the
   * picker's cue.
   */
  private fun resolve(preference: KernelPreference?, catalogue: KernelSpecModels): KernelChoice? {
    preference ?: return null
    return catalogue.preferredKernelName(preference)
      ?.let { KernelChoice.Spec(it) }
      ?: throw KernelPickRequiredException(preference.name.orEmpty())
  }

  /** `specs[name]?.display_name ?? name` on the name about to be asked for - see [onPendingKernelName]. */
  private fun reportPending(name: String, catalogue: KernelSpecModels) {
    if (name.isEmpty()) return
    onPendingKernelName(catalogue.named(name)?.displayName ?: name)
  }

  /**
   * `SessionContext.changeKernel` (`sessioncontext.tsx:956-960`): the session is patched when one
   * exists - its id survives, the kernel behind it is swapped - and the choice becomes a connect
   * when none does. The bound kernel's *name* is then the preference, the same write the
   * reference's `_updateSpec` makes to `metadata.kernelspec` (`notebook/panel.ts`).
   */
  suspend fun changeKernel(choice: KernelChoice): KernelSession {
    (choice as? KernelChoice.Spec)?.let { spec ->
      reportPending(spec.name, kernelSpecs.specs(space))
    }
    // A PATCH cannot reach a session whose server is gone, so a stale refusal lands as the
    // *start* the no-session half already is - the chosen kernel connected fresh.
    val bound = try {
      opened?.let { kernelGateway.changeKernel(it, choice) }
    } catch (_: StaleKernelSessionException) {
      publish(null)
      null
    } ?: kernelGateway.connect(space, documentPath(), choice, sessionType)
    preferredKernel.set(KernelPreference(name = bound.kernelName))
    publish(bound)
    return bound
  }

  /**
   * `kernelChanged` to [endIfMatches]' `disposed`: the kernel under *this* session was swapped by
   * another holder (a notebook whose kernel a console shares, the picker's `PATCH` issued
   * elsewhere). The session id is unchanged - `opened` takes the rebound session and the
   * preference follows it, or the next use would address a kernel the server already shut down.
   */
  fun rebindIfMatches(rebound: KernelSession) {
    val current = openedSession.get() ?: return
    if (current.serverSessionId != rebound.serverSessionId) return
    preferredKernel.set(KernelPreference(name = rebound.kernelName))
    if (openedSession.compareAndSet(current, rebound)) report(rebound)
  }

  /**
   * Runs [use] against the open session, opening a fresh one and trying once more if the session
   * belonged to a server that has since stopped.
   *
   * **The app stopped that server on its own policy, so it brings it back rather than reporting
   * it.** The reference has no equivalent: nothing there stops a server behind the
   * client, so a dead kernel is always news and `SessionContext` displays its error
   * (`packages/apputils/src/sessioncontext.tsx:1167`). Exactly one retry - a second refusal is a
   * real failure and belongs to the caller.
   */
  @Suppress("SwallowedException") // the refusal is the instruction to reconnect, not an error to report
  suspend fun <T> reopeningIfStale(use: suspend (KernelSession) -> T): T =
    try {
      use(open())
    } catch (stale: StaleKernelSessionException) {
      publish(null)
      use(open())
    }

  /**
   * Runs [use] against the session already open, and does nothing when none is - for an ask about
   * work the kernel is already doing (Stop, answering a prompt), where starting a kernel to ask
   * would be asking one that never heard of it.
   *
   * A stale refusal is not reopened the way [reopeningIfStale] does: the kernel it named died with
   * its server, so there is nothing left to stop or answer - but the dead session must not stay
   * claimed, which is what `session.disposed` already owns elsewhere.
   *
   * ```
   * session.whileOpen { open -> gateway.interrupt(open) }
   * ```
   */
  @Suppress("SwallowedException") // the refusal means the kernel is already gone, which is the ask's own outcome
  suspend fun whileOpen(use: suspend (KernelSession) -> Unit) {
    val open = opened ?: return
    try {
      use(open)
    } catch (_: StaleKernelSessionException) {
      endIfMatches(open.serverSessionId)
    }
  }

  /** Hands back the open session and forgets it, for a caller that is closing the socket. */
  fun forget(): KernelSession? {
    val forgotten = openedSession.getAndSet(null)
    report(null)
    return forgotten
  }

  /**
   * `session.disposed`'s landing - the session ended *elsewhere* (the Running panel's shutdown,
   * the server forgetting it, the server being replaced), so this notebook's claim on it goes
   * and the kernel indicator lands on "No Kernel" the way the reference's does
   * (`sessioncontext.tsx`'s `noKernelName`). A session it is not about is left alone - the
   * emission names one serverSessionId and only a match ends here.
   */
  fun endIfMatches(serverSessionId: String) {
    val ended = openedSession.get() ?: return
    if (ended.serverSessionId != serverSessionId) return
    if (openedSession.compareAndSet(ended, null)) report(null)
  }

  /** Stores [session] and reports it - the one write path, so no change goes unreported. */
  private fun publish(session: KernelSession?) {
    openedSession.set(session)
    report(session)
  }

  private fun report(session: KernelSession?) {
    onConnectedChanged(session != null)
    if (session != null) onBound(session)
  }
}
