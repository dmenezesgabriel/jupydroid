package com.jupydroid.app.data.space

import android.system.Os
import com.jupydroid.app.domain.port.SiblingProotEvent
import com.jupydroid.app.domain.port.SiblingProotLaunch
import com.jupydroid.app.domain.port.SiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotProcess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream

/**
 * The real [SiblingProotLauncher]: execs the app's `libproot.so` beside the Space's own proot -
 * a **sibling**, because a tracee cannot trace - with the already-translated argv it was handed
 * and the guest's own environment plus only what proot itself needs (`ProotCommand.environment`).
 *
 * The request environment replaces the app's whole one, like `SpaceRuntime.spaceProcess` does
 * for Space processes: an `ANDROID_`/`LD_` name from the host process would otherwise leak into
 * the guest.
 *
 * ```
 * ProotSiblingLauncher(File(applicationInfo.nativeLibraryDir)).launch(translated)
 * ```
 */
class ProotSiblingLauncher(private val nativeLibraryDir: File) : SiblingProotLauncher {

  override fun launch(launch: SiblingProotLaunch): SiblingProotProcess {
    val argv = listOf(File(nativeLibraryDir, ProotCommand.PROOT).path, "-r", launch.rootfsPath) +
      launch.prootArgs + launch.command
    val builder = ProcessBuilder(argv).apply {
      environment().clear()
      environment().putAll(launch.env + prootEnvironmentFor(launch))
      launch.ptySlavePath?.let { attachPty(it) }
    }
    return ProotSiblingProcess(builder.start(), argv)
  }

  /** What proot itself reads - the loader and its tmp dir, rooted at this guest's own rootfs. */
  private fun prootEnvironmentFor(launch: SiblingProotLaunch): Map<String, String> =
    ProotCommand(nativeLibraryDir, File(launch.rootfsPath)).environment()

  /** [ptySlavePath] is the `/dev/pts/N` the client's `openpty` made; it is all three stdio at once. */
  private fun ProcessBuilder.attachPty(ptySlavePath: String) {
    val slave = File(ptySlavePath)
    redirectInput(slave)
    redirectOutput(slave)
    redirectError(slave)
  }
}

/**
 * One running guest: a [Process] behind the port's surface - the byte pumps and the exit wait
 * exposed as a flow, signals forwarded to the proot itself (`Os.kill`), [destroy] the
 * client-gone teardown.
 *
 * `events()` waits the process **and** drains both pipes before emitting
 * [SiblingProotEvent.Exited], so the last buffered line can never arrive after the status. A
 * collector that walks away mid-run destroys the guest - the alternative is an orphan proot
 * with a still-running tracee.
 */
private class ProotSiblingProcess(private val process: Process, argv: List<String>) : SiblingProotProcess {

  /** The spawn argv as `/proc/<pid>/cmdline` renders it - the launch's own unique signature. */
  private val cmdline = argv.joinToString("\u0000", postfix = "\u0000")

  override fun write(bytes: ByteArray) {
    process.outputStream.write(bytes)
    process.outputStream.flush()
  }

  override fun closeStdin() = process.outputStream.close()

  /**
   * Sent to the proot, which mediates it to the tracee the same way a terminal's would arrive.
   * Android's `Process` exposes no pid, so the child is found by its exact argv under `/proc` -
   * only this app's own proot processes match.
   */
  override fun signal(signal: Int) {
    val pid = File("/proc").listFiles()
      ?.filter { it.name.firstOrNull()?.isDigit() == true }
      ?.firstOrNull { runCatching { File(it, "cmdline").readText() }.getOrNull() == cmdline }
      ?.name?.toInt() ?: return
    Os.kill(pid, signal)
  }

  /** SIGTERM to the proot; `--kill-on-exit` (always in the spawned argv) sweeps what it traced. */
  override fun destroy() = process.destroy()

  override fun events(): Flow<SiblingProotEvent> = callbackFlow {
    pumpUntilExit()
    awaitClose { process.destroy() }
  }

  /**
   * The guest's pipes and its exit as one flow of events. A named unit, so the pumps' own lambdas
   * sit one level inside it rather than three inside [events].
   */
  private fun ProducerScope<SiblingProotEvent>.pumpUntilExit() {
    val pumps = listOf(
      async(Dispatchers.IO) { pump(process.inputStream) { trySend(SiblingProotEvent.Stdout(it)) } },
      async(Dispatchers.IO) { pump(process.errorStream) { trySend(SiblingProotEvent.Stderr(it)) } },
    )
    val exitCode = async(Dispatchers.IO) { process.waitFor() }
    launch {
      val code = exitCode.await()
      awaitAll(*pumps.toTypedArray()) // the pipes drain after the death rattle
      trySend(SiblingProotEvent.Exited(code))
      close()
    }
  }

  /** A destroyed process closes its pipes under the drain; that reads as its EOF, not a fault. */
  private suspend fun pump(stream: InputStream, emit: (ByteArray) -> Unit) {
    val buffer = ByteArray(8192)
    while (true) {
      val read = runCatching { stream.read(buffer) }.getOrElse { return }
      if (read < 0) return
      emit(buffer.copyOf(read))
    }
  }
}
