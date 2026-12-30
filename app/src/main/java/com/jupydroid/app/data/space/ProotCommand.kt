package com.jupydroid.app.data.space

import java.io.File

/**
 * **How a process runs inside a Space's private root: under proot, with [root] as `/`** (ADR-0073).
 *
 * proot is a `nativeLibraryDir` ELF because at targetSdk 36 nothing under `filesDir` may be
 * `execve`d. For the same reason its loader ships beside it and [environment] names it in
 * `PROOT_LOADER`: unset, proot writes its embedded loader under `PROOT_TMP_DIR`, which is
 * `filesDir`, and execs it from there. `-0` reports uid 0, which `apk add` needs.
 *
 * ```
 * val proot = ProotCommand(File(applicationInfo.nativeLibraryDir), spaceDir)
 * ProcessBuilder(proot.argv(listOf("/bin/sh", "-c", "true")))
 *   .apply { environment().putAll(proot.environment()) }
 * ```
 */
data class ProotCommand(
  val nativeLibraryDir: File,
  val root: File,
  val inRootWorkingDir: String = "/",
  /** The device-shared gnu payload bound into this Space, when one is installed beside it. */
  val sharedGnu: SpaceGnuStore? = null,
) {
  /**
   * [command], named by its in-root path, run with [root] as `/` from [inRootWorkingDir], and `/dev`
   * and `/proc` bound through.
   *
   * [killOnExit] has proot kill every process still running once [command] exits, before it
   * returns. Without it proot waits for them, so a guest that outlives its own bound keeps the
   * caller open; a SIGKILLed proot takes what it traces with it either way, because the build's
   * proot sets `PTRACE_O_EXITKILL` (`tools/proot/patches/exitkill.patch`).
   */
  fun argv(command: List<String>, killOnExit: Boolean = false): List<String> = listOfNotNull(
    File(nativeLibraryDir, PROOT).path,
    KILL_ON_EXIT.takeIf { killOnExit },
    "-r",
    root.path,
    "-0",
    "-w",
    inRootWorkingDir,
    "-b",
    "/dev",
    // Android's /dev has no shm, and POSIX shm_open/sem_open need a real dir to hold their files:
    // the Space's own dev-shm goes over the guest's /dev/shm (SpaceDirs.ensure provisions it).
    "-b",
    "${File(root, SPACE_DEV_SHM_DIR).path}:/dev/shm",
    "-b",
    "/proc",
  ) + sharedGnuBindArguments() + listOf(
    // Android's sepolicy refuses link()/linkat() in app-private storage outright (measured:
    // `ln` answers EACCES on a fresh file in the Space root), and guest packages ship
    // hardlinks — apk's zsh ships bin/zsh-5.9 as one to bin/zsh, and its extract died
    // `failed to extract bin/zsh-5.9: Permission denied`. proot's own link2symlink
    // extension turns a guest link() into host rename+symlink, which the platform does
    // allow — the mechanism proot-distro@f8abdd9957f80586fb184fdd7d558950b8e641db
    // enables by default for the same reason (proot_distro/commands/login/proot_cmd.py).
    "--link2symlink",
  ) + command

  /**
   * The shared gnu payload's binds plus this Space's pip.conf over the payload's copy: the
   * Space's file stays editable while every other payload path is the read-only shared store.
   */
  private fun sharedGnuBindArguments(): List<String> {
    val store = sharedGnu?.takeIf { it.hasPayload() } ?: return emptyList()
    val pipBind = pipConfBindArguments()
    return store.bindArguments() + pipBind
  }

  /** The Space's own pip.conf bound over the shared payload's copy, when the Space carries one. */
  private fun pipConfBindArguments(): List<String> {
    val pipConf = File(root, GnuPipConfig.PIP_CONF_PATH)
    if (!pipConf.isFile) return emptyList()
    return listOf("-b", "${pipConf.path}:${GnuPipConfig.GUEST_PIP_CONF_PATH}")
  }

  /**
   * What proot itself reads, as opposed to what the process it runs reads.
   *
   * `PROOT_L2S_DIR` is where `--link2symlink` keeps the file behind each faked hard link: one
   * directory of the Space's own, so a guest listing shows the link alone and a tool that links a
   * tree entry by entry copies it (`tools/proot/patches/link2symlink-l2s-dir.patch`). The
   * extension creates it on the first link, so a rootfs nothing has linked in needs nothing.
   */
  fun environment(): Map<String, String> = mapOf(
    "PROOT_LOADER" to File(nativeLibraryDir, PROOT_LOADER).path,
    "PROOT_TMP_DIR" to File(root, "tmp").path,
    "PROOT_L2S_DIR" to File(root, LINK2SYMLINK_DIR).path,
  ) + sharedGnuReadOnlyEnvironment()

  /**
   * The store path the patched tracer keeps read-only for the guest (`tools/proot/patches/`):
   * a write, delete or chmod through the binds fails with `EROFS`, so no Space can change what
   * another reads (ADR-0073).
   */
  private fun sharedGnuReadOnlyEnvironment(): Map<String, String> {
    val readOnly = sharedGnu?.readOnlyPaths() ?: return emptyMap()
    return mapOf(SpaceGnuStore.READ_ONLY_PATHS_VARIABLE to readOnly)
  }

  companion object {
    /** Both staged into arm64 `jniLibs` by `scripts/stage_proot.py`. */
    const val PROOT = "libproot.so"
    const val PROOT_LOADER = "libproot-loader.so"

    /** In the shipped proot 5.4.0's own option list (`strings libproot.so`). */
    private const val KILL_ON_EXIT = "--kill-on-exit"
  }
}
