package com.jupydroid.app.data.space

import android.os.FileObserver
import com.jupydroid.app.data.disk.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/** POSIX 0755, for the files a process in the Space execs - helpers, wrappers. */
internal val EXECUTABLE_SCRIPT_MODE: Set<PosixFilePermission> = setOf(
  PosixFilePermission.OWNER_READ,
  PosixFilePermission.OWNER_WRITE,
  PosixFilePermission.OWNER_EXECUTE,
  PosixFilePermission.GROUP_READ,
  PosixFilePermission.GROUP_EXECUTE,
  PosixFilePermission.OTHERS_READ,
  PosixFilePermission.OTHERS_EXECUTE,
)

/**
 * The gnu side's console scripts, answered by name in the terminal.
 *
 * A `%pip` cell installs under the glibc interpreter: the script lands in `pkgs-gnu/bin` with an
 * `/opt/gnu/python/...` shebang, while the terminal's PATH is the musl side's ([SpaceRuntime]'s
 * environment names `/pkgs/bin`, never `pkgs-gnu/bin`) - so the script is `not found`, and run by
 * path it dies anyway: the musl `PYTHONUSERBASE` shadows glibc's user site and the musl preloads
 * enter the glibc process. Neither can be fixed on PATH alone, so each script gets a same-named
 * `#!/bin/sh` wrapper in [SpaceDirs.gnuBin] - on PATH after `/pkgs/bin`, keeping musl-side
 * installs shadowing - that `exec`s it under the glibc half of the env split
 * ([SpaceKernelSpec.DEFAULT_KERNEL_ENV], ADR-0166).
 *
 * [sync] runs at every Space start ([installOnStartOf]); [watchIn] keeps it live while the Space
 * runs, so a `%pip` that finishes with a terminal already open resolves on the next command - the
 * terminal's PATH names the mirror dir, not the files, so nothing is respawned. Watching
 * `pkgs-gnu/bin` through inotify hears the kernel's proot writes; `InotifyWorkspaceWatcher`
 * measured `CLOSE_WRITE`/`MOVED_TO` reported for the same path shape.
 *
 * ```
 * GnuConsoleScriptBridge(dirs).sync()                    // at Space start
 * GnuConsoleScriptBridge(dirs).watchIn(applicationScope) // while the server runs
 * ```
 */
class GnuConsoleScriptBridge(private val dirs: SpaceDirs) {
  private val sourceBin: File get() = File(dirs.gnuPkgs, "bin")

  /**
   * Makes [dirs]'s mirror agree with `pkgs-gnu/bin`: a fresh wrapper per regular file, stale
   * wrappers removed - and only the bridge's own files count as stale, so nothing a person left in
   * the directory is deleted.
   */
  suspend fun sync(ioDispatcher: CoroutineDispatcher = Dispatchers.IO) = withContext(ioDispatcher) {
    check(dirs.gnuBin.isDirectory || dirs.gnuBin.mkdirs()) {
      "could not create '${dirs.gnuBin}'; expected a directory for the script wrappers"
    }
    check(sourceBin.isDirectory || sourceBin.mkdirs()) {
      "could not create '$sourceBin'; expected the gnu user base's bin directory"
    }
    val scripts = sourceBin.listFiles()?.filter(File::isFile)?.mapTo(mutableSetOf(), File::getName).orEmpty()
    dropStaleWrappers(scripts)
    scripts.forEach { writeWrapper(it) }
  }

  /**
   * Resyncs on every write heard in `pkgs-gnu/bin` until the returned [Job] is cancelled - one
   * [FileObserver] on the directory itself, pip's burst conflated so an install costs a couple of
   * syncs rather than one per entry it wrote.
   */
  fun watchIn(scope: CoroutineScope): Job = scope.launch {
    sourceBin.changes().conflate().collect { sync() }
  }

  private fun dropStaleWrappers(scripts: Set<String>) {
    dirs.gnuBin.listFiles()
      ?.filter { it.isFile && it.name !in scripts && it.isBridgeWrapper() }
      ?.forEach { check(it.delete()) { "could not delete stale wrapper '$it'; expected it removed" } }
  }

  /** The marker on line 2 is what makes a file deletable by [sync]; a foreign file stays. */
  private fun File.isBridgeWrapper(): Boolean = runCatching {
    bufferedReader().use {
      it.readLine()
      it.readLine()
    }
  }.getOrNull() == WRAPPER_MARKER

  private fun writeWrapper(name: String) {
    val wrapper = File(dirs.gnuBin, name)
    wrapper.writeTextAtomically(wrapperText(name))
    Files.setPosixFilePermissions(wrapper.toPath(), EXECUTABLE_SCRIPT_MODE)
  }

  /**
   * `env K=V` per [SpaceKernelSpec.gnuKernelEnv] entry, single-quoted - the kernelspec's own
   * env is the one source, so a change there cannot leave the wrappers behind.
   */
  private fun wrapperText(name: String): String {
    val env = SpaceKernelSpec.gnuKernelEnv(dirs.spaceDir).entries.joinToString(" ") { (key, value) ->
      "$key=$value".shellQuoted()
    }
    val script = "/$SPACE_GNU_PKGS_DIR/bin/$name".shellQuoted()
    return "#!/bin/sh\n$WRAPPER_MARKER\nexec env $env $script \"\$@\"\n"
  }

  /** [FileObserver] over [this] directory, reporting each write-shape event until closed. */
  private fun File.changes() = callbackFlow {
    val observer = object : FileObserver(this@changes, WATCH_MASK) {
      override fun onEvent(event: Int, path: String?) {
        trySend(Unit)
      }
    }
    observer.startWatching()
    awaitClose { observer.stopWatching() }
  }

  private companion object {
    const val WRAPPER_MARKER = "# jupydroid gnu console-script bridge"

    /** Every way the bin dir's entries change: a script written in place, or atomically renamed in or out. */
    const val WATCH_MASK = FileObserver.CREATE or FileObserver.DELETE or
      FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.CLOSE_WRITE
  }
}
