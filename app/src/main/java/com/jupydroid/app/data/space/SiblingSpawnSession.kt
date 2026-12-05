package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.SiblingProotEvent
import com.jupydroid.app.domain.port.SiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotProcess
import com.jupydroid.app.domain.port.SiblingProotRefusal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicReference

/**
 * One client connection on the spawn socket, run to the guest's end: decode already done
 * ([request]), [SiblingProotTranslation] to the host-side spec, the port's launch, then a duplex
 * pump - the guest's events out as frames, the client's frames in as stdin/signals.
 *
 * Both directions end the session: the guest's exit answers the client and ends its input -
 * a blocked `read` cannot be coroutine-cancelled, and closing an fd does not interrupt a `read`
 * already parked on it, so [closeInput] must be a real shutdown, not a close - and the client
 * walking away destroys the guest (`--kill-on-exit` sweeps its children; `ProotCommand` names
 * the orphan tree otherwise). A refusal answers as guest stderr + exit 125, so the client's
 * view is uniform: output, then a status.
 */
class SiblingSpawnSession(private val spaceDir: File, private val launcher: SiblingProotLauncher) {
  /**
   * Runs one request to completion over the connection's streams. [ptySlavePath] is the resolved
   * `/dev/pts/N`, if any; [closeInput] must interrupt a `read` parked on [input] in another
   * thread (`LocalSocket.shutdownInput`, not `close` - see the class doc).
   */
  suspend fun serve(
    request: SiblingSpawnRequest,
    ptySlavePath: String?,
    input: InputStream,
    output: OutputStream,
    closeInput: () -> Unit = { input.close() },
  ) = coroutineScope {
    val process = spawn(request, ptySlavePath, output) ?: return@coroutineScope
    // The two pumps cancel each other from the IO pool, so the job is published rather than
    // shared as a plain local (ADR-0185).
    val inbound = AtomicReference<Job?>(null)
    val outbound = launchOutbound(process, output, closeInput, inbound)
    inbound.set(launchInbound(process, input, outbound))
  }

  /** The guest's events out, ending the inbound pump once the guest is gone. */
  private fun CoroutineScope.launchOutbound(
    process: SiblingProotProcess,
    output: OutputStream,
    closeInput: () -> Unit,
    inbound: AtomicReference<Job?>,
  ): Job = launch {
    pumpEventsOut(process, output, closeInput) { cancelInbound(inbound) }
  }

  /** The client's frames in, ending the outbound pump once the client is gone. */
  private fun CoroutineScope.launchInbound(process: SiblingProotProcess, input: InputStream, outbound: Job): Job =
    launch {
      pumpFramesIn(process, input) { outbound.cancel() }
    }

  private fun cancelInbound(inbound: AtomicReference<Job?>) {
    val job = inbound.get()
    job?.cancel()
  }

  /** The guest's events out as frames; its end closes the client's input so the peer pump can leave. */
  private suspend fun pumpEventsOut(
    process: SiblingProotProcess,
    output: OutputStream,
    closeInput: () -> Unit,
    endPeer: () -> Unit,
  ) {
    try {
      process.events().collect { SiblingLaunchCodec.writeFrame(output, it.toFrame()) }
    } finally {
      runCatching { closeInput() }
      endPeer()
    }
  }

  /** The client's frames in as stdin/signals; a dead or garbage-talking client reads as one that walked away. */
  private suspend fun pumpFramesIn(process: SiblingProotProcess, input: InputStream, endPeer: () -> Unit) {
    try {
      while (true) {
        val frame = SiblingLaunchCodec.readFrame(input) ?: break
        applyFrame(frame, process)
      }
    } catch (_: Exception) {
      // The read already means the client is gone.
    } finally {
      process.destroy()
      endPeer()
    }
  }

  /** One client frame's effect on the guest. Stdout/Stderr/Exited never travel this way. */
  private fun applyFrame(frame: SiblingFrame, process: SiblingProotProcess) {
    when (frame) {
      is SiblingFrame.Stdin -> process.write(frame.bytes)
      SiblingFrame.StdinEof -> process.closeStdin()
      is SiblingFrame.Signal -> process.signal(frame.signo)
      // Listed, so a new kind is a compile error.
      is SiblingFrame.Stdout, is SiblingFrame.Stderr, is SiblingFrame.Exited -> Unit
    }
  }

  private fun spawn(request: SiblingSpawnRequest, ptySlavePath: String?, output: OutputStream): SiblingProotProcess? =
    try {
      launcher.launch(SiblingProotTranslation.toLaunch(request, spaceDir, ptySlavePath))
    } catch (e: SiblingProotRefusal) {
      refuse(output, e)
      null
    } catch (e: java.io.IOException) {
      // The spawn itself failed - proot missing, pty gone - answered like a refusal.
      refuse(output, SiblingProotRefusal("the spawn could not start: ${e.message}"))
      null
    }

  private fun refuse(output: OutputStream, e: SiblingProotRefusal) {
    SiblingLaunchCodec.writeFrame(output, SiblingFrame.Stderr(e.message!!.toByteArray()))
    SiblingLaunchCodec.writeFrame(output, SiblingFrame.Exited(REFUSAL_EXIT))
  }

  private fun SiblingProotEvent.toFrame(): SiblingFrame = when (this) {
    is SiblingProotEvent.Stdout -> SiblingFrame.Stdout(bytes)
    is SiblingProotEvent.Stderr -> SiblingFrame.Stderr(bytes)
    is SiblingProotEvent.Exited -> SiblingFrame.Exited(exitCode)
  }

  companion object {
    /** The shell convention for "the command could not run" - what `docker`'s own client prints past. */
    const val REFUSAL_EXIT = 125
  }
}
