package com.jupydroid.app.data.space

import java.io.File

/** The extra proot binds and environment a guest gets from [GuestPreloadPolicy]. */
data class GuestPreload(val prootArgs: List<String>, val env: Map<String, String>)

/**
 * Which of the Space's `LD_PRELOAD` shims a container gets, decided by the guest's own
 * libc - never by the Space's. A container's interpreter is its loader file
 * (`lib/ld-musl-*` for musl, `lib/ld-linux-*` for glibc), and the shim build must match
 * it: a musl-linked `.so` preloaded into a glibc process - or the reverse - is the
 * cross-loading failure ADR-0166's interpreter split exists to avoid. A rootfs whose
 * lib/ names neither loader is one the policy cannot type, so it preloads nothing
 * rather than guessing a set.
 *
 * The two sets answer the same platform denial in each libc's own build: SELinux
 * refuses `link()` to app processes, so musl's `/proc/self/fd` publish paths
 * (`tools/rootfs/proc_fd_shim.c` - measured: `apk add` fails `Permission denied`
 * without it) and both libcs' `sem_open` name publish
 * (`tools/rootfs/shm_sem_shim.c`, `tools/rootfs/gnu/shm_sem_shim.c` for the glibc
 * build the gnu payload extracts) need their libc's interposer. The seccomp refusal
 * answer splits the same way: musl carries its `sigsys_report` handler like the
 * Space's own processes, while a glibc guest is launched with `PROOT_SIGSYS_ENOSYS`
 * because delivering the signal to a glibc thread was measured fatal (ADR-0166).
 * `apk` and `apt` resolve DNS through the container's own `/etc/resolv.conf`, which
 * proot-distro already writes - no resolver shim crosses.
 *
 * Shims bind under [GUEST_SHIM_DIR] rather than a path the guest has: proot
 * canonicalizes only the bind's host side (proot 5.4.0 `path/binding.c`
 * `new_binding`), so the destination needs no directory inside the container - the
 * same reason `--rootfs=.` guests cannot name the Space's `/lib` directly.
 */
object GuestPreloadPolicy {
  /** Where the bound shims appear inside the guest - one dir, clearly not the image's own. */
  const val GUEST_SHIM_DIR = "/jupydroid"

  /** The binds and env for a launch into [rootfs]; empty when the guest cannot be typed. */
  fun forGuest(rootfs: File, spaceDir: File): GuestPreload {
    val libc = libcOf(rootfs) ?: return GuestPreload(emptyList(), emptyMap())
    val policy = POLICIES.getValue(libc)
    val shimPaths = policy.shimPaths
    val shims = shimPaths.mapNotNull { gnuPayloadFile(spaceDir, it) }
    return GuestPreload(
      prootArgs = shims.map { "--bind=${it.path}:$GUEST_SHIM_DIR/${it.name}" },
      env = policy.env + preloadVarOf(shims),
    )
  }

  /** The rootfs's interpreter, read off its loader - the one marker package files cannot fake. */
  private fun libcOf(rootfs: File): GuestLibc? {
    val names = LOADER_DIRS.flatMap { File(rootfs, it).list()?.toList() ?: emptyList() }
    return GuestLibc.entries.firstOrNull { libc -> names.any { it.startsWith(libc.loaderPrefix) } }
  }

  /** One row per interpreter - a third libc is a row with its own loader, not another branch. */
  private enum class GuestLibc(val loaderPrefix: String) {
    MUSL(MUSL_LOADER),
    GNU(GNU_LOADER),
  }

  /** `LD_PRELOAD` is absent when no shim landed - a glibc guest with an empty preload still gets its row's env. */
  private fun preloadVarOf(shims: List<File>): Map<String, String> {
    if (shims.isEmpty()) return emptyMap()
    return mapOf("LD_PRELOAD" to shims.joinToString(" ") { "$GUEST_SHIM_DIR/${it.name}" })
  }

  /**
   * One row per interpreter - a third libc is a row, not a branch. `env` lands on
   * every launch into that libc, shim or none: glibc's `PROOT_SIGSYS_ENOSYS` is the
   * answer the patched proot writes (`-ENOSYS`) in place of the seccomp `SIGSYS` whose
   * delivery is fatal under glibc threads; musl keeps its `sigsys_report` handler in
   * the shim list instead (ADR-0166; tools/proot/patches/seccomp-sigsys-enosys.patch).
   */
  private class LibcPolicy(val shimPaths: List<String>, val env: Map<String, String> = emptyMap())

  private val POLICIES = mapOf(
    GuestLibc.MUSL to LibcPolicy(
      listOf("lib/libsigsys_report.so", "lib/libproc_fd_shim.so", "lib/libshm_sem_shim.so"),
    ),
    GuestLibc.GNU to LibcPolicy(
      listOf(
        "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so",
        "usr/lib/aarch64-linux-gnu/liblink_shim.so",
      ),
      mapOf("PROOT_SIGSYS_ENOSYS" to "1"),
    ),
  )

  /**
   * Where container layouts put their loaders, in check order: `lib/` first (alpine,
   * debian, ubuntu), then the multilib and multiarch spellings.
   */
  private val LOADER_DIRS = listOf("lib", "lib64", "usr/lib", "lib/aarch64-linux-gnu", "usr/lib/aarch64-linux-gnu")

  private const val MUSL_LOADER = "ld-musl-"
  private const val GNU_LOADER = "ld-linux-"
}
