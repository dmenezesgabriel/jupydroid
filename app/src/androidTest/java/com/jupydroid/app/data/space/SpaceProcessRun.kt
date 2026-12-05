package com.jupydroid.app.data.space

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.domain.port.SpaceShellEvent
import java.io.File
import java.io.RandomAccessFile

/** What a Space process did: the command, how it exited, and everything it printed. */
data class SpaceProcessRun(val command: String, val exitCode: Int, val output: String)

/**
 * Runs a command **in this app's process**, which is the only place the question means anything.
 *
 * **This is the gate the first attempt was missing.** That one proved the shell through
 * `adb shell run-as`, which is not zygote-spawned and so carries no app seccomp filter. Under
 * the filter every applet died, having printed nothing - which `run-as` could never show.
 *
 * So this is a plain [ProcessBuilder] started from an instrumented test, which runs *inside* the
 * app process: the child is a sibling of the one `jupyter_server` forks, under the same filter,
 * with the same environment. **Nothing that uses this may shell out through `run-as`** - that is
 * the whole defect.
 *
 * [runtime] is whichever Space the command runs in - `base` unless a caller names another, so a
 * second Space's process gets that Space's `HOME`, `TMPDIR` and user base rather than base's.
 *
 * ```
 * val run = runInSpace(SPACE_SHELL, "-c", "python3 --version")
 * ```
 */
fun runInSpace(
  vararg command: String,
  runtime: SpaceRuntime = baseSpaceRuntime(InstrumentationRegistry.getInstrumentation().targetContext),
  extraEnv: Map<String, String> = emptyMap(),
): SpaceProcessRun {
  // execProcessBuilder replaces Android's own PATH and linker variables with the Space's, the same
  // way it does for the language server.
  val process = runtime.execProcessBuilder(command.toList(), extraEnv = extraEnv)
    .redirectErrorStream(true)
    .start()
  val output = process.inputStream.bufferedReader().use { it.readText() }
  return SpaceProcessRun(command.joinToString(" "), process.waitFor(), output)
    .also { Log.i(SPACE_LOG_TAG, "space run: $it") }
}

/**
 * The SIGSYS log's length now, in bytes. Take it before a run and pass it to
 * [seccompRefusalsSince], so a line an earlier session appended cannot fail this run.
 *
 * ```
 * val mark = seccompLogMark(baseDir)
 * runInSpace(SPACE_SHELL, "-c", "python3 --version")
 * seccompRefusalsSince(baseDir, mark)
 * ```
 */
fun seccompLogMark(baseDir: File): Long = File(baseDir, SIGSYS_LOG_PATH).length()

/**
 * The refusals the SIGSYS handler appended since [mark], minus the ones a Space workload sets
 * off and survives.
 *
 * `mbind` (235 on aarch64) is numpy's on import, and `io_uring_setup` (425) is node's libuv
 * probing at startup - a harness's install runs node, so the log sees it even with the harness
 * later removed. ADR-0004's report-and-return leaves both working: the caller gets ENOSYS and
 * falls back. The log is shared by every Space process and never cleared, so [mark] is what
 * makes the answer this run's rather than the Space's history. A file shorter than [mark] was
 * replaced, so every line in it is new.
 */
fun seccompRefusalsSince(baseDir: File, mark: Long): List<String> {
  val log = File(baseDir, SIGSYS_LOG_PATH).takeIf { it.isFile } ?: return emptyList()
  val appended = RandomAccessFile(log, "r").use { file ->
    val start = mark.takeIf { it <= file.length() } ?: 0L
    file.seek(start)
    val bytes = ByteArray((file.length() - start).toInt())
    file.readFully(bytes)
    bytes.decodeToString()
  }
  val lines = appended.lines()
  return lines.filter(::outsideTheToleratedSet)
}

/** A line this assertion counts: not blank, and not one the tolerated set names. */
private fun outsideTheToleratedSet(line: String): Boolean =
  line.isNotBlank() && TOLERATED_REFUSALS.none { tolerated -> tolerated in line }

/**
 * Syscall numbers rather than names because the log records numbers and no table maps them per
 * ABI: 235 is `mbind` on aarch64, 425 is `io_uring_setup` on both shipped ABIs.
 */
private val TOLERATED_REFUSALS = setOf("syscall=235", "syscall=425")

/** In the Space's own tmp/, where `SpaceRuntime.sigsysHandler` points `JUPYDROID_SIGSYS_LOG`. */
internal const val SIGSYS_LOG_PATH = "tmp/sigsys.log"

/** `adb logcat -s JupydroidSpace`, the filter every Space investigation already uses. */
const val SPACE_LOG_TAG = "JupydroidSpace"

/** The [SpaceShellEvent.Output] lines of a `SpaceShell.run` result - what the script printed. */
fun List<SpaceShellEvent>.outputLines(): List<String> = filterIsInstance<SpaceShellEvent.Output>().map { it.line }
