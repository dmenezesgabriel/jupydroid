package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/**
 * One Space's spare kernel: started with its server, claimed by the first session that suits it, or
 * retired when the first session cannot bind it (ADR-0080, ADR-0214).
 *
 * A claim and a retirement are the two possible ends of the one spare, and they compete for the same
 * reference: whichever takes it out first decides, and the other finds nothing. The retirement is
 * off the caller's path and waits a spare still starting out rather than cancelling it - a cancelled
 * `POST api/kernels` can leave a kernel whose id nobody holds.
 *
 * ```
 * val spares = SpareKernels(applicationScope, lifecycle, log)
 * spares.prestart(connection)
 * spares.claim { it.kernelName == "python3" } ?: spares.retire()
 * ```
 */
class SpareKernels(
  private val scope: CoroutineScope,
  private val lifecycle: SpareKernelLifecycle,
  private val log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
) {
  private class Spare(val connection: ServerConnection, private val started: Deferred<BareKernel?>) {
    suspend fun kernel(): BareKernel? = started.await()

    fun cancel() = started.cancel()
  }

  private val spare = AtomicReference<Spare?>(null)

  /** Starts this server's spare; a replacement server's spare is cancelled with it. */
  fun prestart(connection: ServerConnection) {
    val next = Spare(connection, scope.async { start(connection) })
    val replaced = spare.getAndSet(next)
    replaced?.cancel()
  }

  /**
   * The spare, handed out once, when [accepts] it. A spare still starting is waited for: a second
   * kernel would be one nobody uses, and the kernel's socket waits for its first answer anyway.
   */
  suspend fun claim(accepts: (BareKernel) -> Boolean): BareKernel? {
    val pending = spare.get()
    val kernel = pending?.kernel()
    return kernel?.takeIf { accepts(it) && spare.compareAndSet(pending, null) }
  }

  /**
   * Ends the spare no session bound. One atomic take, so it races [claim] for the same reference
   * and exactly one of them decides the kernel's fate.
   */
  fun retire() {
    val pending = spare.getAndSet(null) ?: return
    scope.launch { end(pending) }
  }

  /** The server is going away and takes its spare with it; a cancelled start is not a failure. */
  fun cancel() {
    val pending = spare.getAndSet(null)
    pending?.cancel()
  }

  /** The spare's start, with its outcome logged: an optimisation, never a reason to fail. */
  private suspend fun start(connection: ServerConnection): BareKernel? {
    val started = runCatching { lifecycle.start(connection) }
    started.onSuccess(::reportStarted)
    started.onFailure { failure ->
      // A cancelled spare is the server it belonged to going away, not a spare that failed.
      if (failure is CancellationException) throw failure
      log.failed(KernelLog.SPARE_FAILED, failure)
    }
    return started.getOrNull()
  }

  private fun reportStarted(kernel: BareKernel) {
    log.reached(KernelLog.SPARE_STARTED, mapOf("kernelId" to kernel.kernelId, "name" to kernel.kernelName))
  }

  private suspend fun end(pending: Spare) {
    val kernel = pending.kernel() ?: return
    val outcome = runCatching { lifecycle.shutdown(pending.connection, kernel) }
    outcome.onSuccess { log.reached(KernelLog.SPARE_RETIRED, mapOf("kernelId" to kernel.kernelId)) }
    outcome.onFailure { failure ->
      if (failure is CancellationException) throw failure
      log.failed(KernelLog.SPARE_RETIRE_FAILED, failure)
    }
  }
}
