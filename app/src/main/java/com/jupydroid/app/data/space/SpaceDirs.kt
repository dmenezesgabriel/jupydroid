package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.deleteTreeUnlinkingLinks
import java.io.File
import java.nio.file.Files

/** The musl interpreter's user base: `pkgs` on disk, `/pkgs` inside the root. */
const val SPACE_PKGS_DIR = "pkgs"

/**
 * The gnu interpreter's own user base (ADR-0166): a musl wheel's `libc.musl` dependency must
 * never load into a glibc process, so the two installs never share a site directory.
 */
const val SPACE_GNU_PKGS_DIR = "pkgs-gnu"

/**
 * The Space's own `/dev/shm` backing dir: bound over the guest's `/dev/shm` by every proot
 * command line (ProotCommand.argv), since Android's `/dev` has no `shm` to pass through.
 */
const val SPACE_DEV_SHM_DIR = "dev-shm"

/**
 * Where `--link2symlink` keeps the file behind each faked hard link, as `PROOT_L2S_DIR`
 * (`ProotCommand.environment`): the guest sees `/.l2s`, and every other directory in it lists the
 * link alone. The extension creates it on the first link, so nothing provisions it.
 */
const val LINK2SYMLINK_DIR = ".l2s"

/**
 * The writable directories a Space's processes need, provisioned the first time the Space runs.
 *
 * First launch rather than create, because creating is not the only way a directory becomes a
 * Space: `DiskSpaceRepository`'s scan counts any directory holding `config.json` (ADR-0010), so a
 * Space can exist that nothing ever provisioned. `base` already carries these from its rootfs
 * tarball, which makes [ensure] a no-op there.
 *
 * ```
 * SpaceDirs(spaceDirIn(spacesDir(context), space.id)).ensure()
 * ```
 */
class SpaceDirs(val spaceDir: File) {
  /** The server's root and the kernel's `HOME`; see [notebookWorkspaceIn]. */
  val workspace: File get() = notebookWorkspaceIn(spaceDir)

  /** `JUPYTER_RUNTIME_DIR`, where the server's `jpserver-*.json` and its log land. */
  val runtime: File get() = File(spaceDir, "run")

  /** `TMPDIR`, and where the SIGSYS handler's log lands. */
  val tmp: File get() = File(spaceDir, "tmp")

  /** `PYTHONUSERBASE`: what `pip` installs into this Space, and its console scripts under `bin`. */
  val pkgs: File get() = File(spaceDir, SPACE_PKGS_DIR)

  /**
   * The app's archive of finished server logs - one `jupyter_server-*.log` per run, pruned under
   * the error log's caps so a restart does not overwrite the run before it (ADR-0167). Not one of
   * the Space's writable dirs: [ensure] does not provision it and no process needs it; the
   * launcher's rotation creates it on the first archive.
   */
  val serverLogs: File get() = File(spaceDir, "server-logs")

  /** The gnu kernel's own `PYTHONUSERBASE` - separate from [pkgs] so the two libcs never share wheels. */
  val gnuPkgs: File get() = File(spaceDir, SPACE_GNU_PKGS_DIR)

  /**
   * `pkgs-gnu/bin`'s scripts as the terminal meets them: a same-named `#!/bin/sh` wrapper per
   * script, exec'ing it under the glibc kernel env ([GnuConsoleScriptBridge]). On PATH after
   * `pkgs/bin`, so a musl-side install still shadows ([SpaceRuntime]'s environment).
   */
  val gnuBin: File get() = File(spaceDir, "gnu-bin")

  /**
   * Bound over guest `/dev/shm` so POSIX `shm_open`/`sem_open` have a real directory to write
   * their files in. musl's are plain opens and work here; glibc's still refuse, because glibc
   * also statfs-checks that `/dev/shm` is a tmpfs - which no unrooted bind can satisfy.
   */
  val devShm: File get() = File(spaceDir, SPACE_DEV_SHM_DIR)

  /**
   * [dir]'s path as a process in this Space sees it: the Space is its own `/` under proot
   * (ADR-0073), so that is its path under [spaceDir]. `inRoot(workspace)` is `/home/jupydroid`.
   */
  fun inRoot(dir: File): String {
    require(dir.startsWith(spaceDir)) { "'$dir' is outside the Space '$spaceDir'; expected a path under it" }
    return "/" + dir.relativeTo(spaceDir).invariantSeparatorsPath
  }

  /** Creates whichever of the Space's writable directories are missing; never touches their contents. */
  fun ensure() {
    listOf(workspace, runtime, tmp, pkgs, gnuPkgs, gnuBin, devShm).forEach { dir ->
      check(dir.isDirectory || dir.mkdirs()) { "could not create '$dir': expected a directory, found ${shapeOf(dir)}" }
    }
  }

  /**
   * Empties [runtime] and keeps the directory, so a server starts beside only its own files.
   *
   * A killed server removes nothing: its `jpserver-<pid>-open.html`, `jpserver-mcp-<pid>.json` and
   * kernels' `kernel-<uuid>-ipc-<n>` sockets stayed, one set per start (ADR-0128). Nothing in it
   * outlives a start - the server log was archived by the launcher's rotation before this clear
   * (ADR-0167), and `startup.log` is truncated by the redirect that opens it - so what is cleared
   * is only what a dead process left. Where the directory was never provisioned there is nothing
   * to clear.
   *
   * ```
   * dirs.clearRuntime() // before the server's process is built
   * ```
   */
  fun clearRuntime() = clear(runtime)

  /**
   * Empties [tmp] - the Space's `TMPDIR` - and keeps the directory, so a start begins without the
   * scratch a dead run left: proot writes one `proot-<pid>-XXXXXX` directory per process, a killed
   * interpreter leaves its `ipykernel_*` scratch, and the SIGSYS handler appends its log there.
   * Nothing in it outlives a start - no file the app, a kernel or the server reads back - which is
   * why the moment is the start and not a cap while the Space runs: at a start nothing of that
   * Space is alive. The directory itself is kept, so a process still holding `TMPDIR` names one
   * that exists.
   *
   * Cleared with [clearRuntime]'s primitive and read back the same way, so the two directories
   * cannot disagree about what "empty" means.
   *
   * ```
   * dirs.clearScratch() // after clearRuntime(), before the server's process is built
   * ```
   */
  fun clearScratch() = clear(tmp)

  /**
   * Empties [dir] and keeps it. Every entry goes through [deleteTreeUnlinkingLinks] (`Files.delete`),
   * never `File.deleteRecursively()`: that fold answers `delete() || !exists()`, and on Android both
   * are false for a non-regular entry, so it reports a removal it did not make. A killed server's
   * sockets and a FIFO survived every start while the fold returned success
   * (`SpaceRunClearDeviceTest`). The directory is read back afterwards, so a clear that could not
   * empty it fails the start instead of leaving a dead token beside the new one.
   */
  private fun clear(dir: File) {
    if (!dir.isDirectory) return
    Files.newDirectoryStream(dir.toPath()).use { entries -> entries.forEach { deleteTreeUnlinkingLinks(it) } }
    val leftover = Files.newDirectoryStream(dir.toPath()).use { entries -> entries.firstOrNull() }
    check(leftover == null) {
      "could not empty '$dir': '$leftover' is still there after deleting every entry; expected an empty directory"
    }
  }

  private fun shapeOf(path: File): String = "a file".takeIf { path.exists() } ?: "nothing (mkdirs failed)"
}
