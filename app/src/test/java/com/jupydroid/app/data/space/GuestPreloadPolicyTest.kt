package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The spawn service's per-guest preload policy: a container's loader names its libc
 * (`lib/ld-musl-*` vs `lib/ld-linux-*`), and that answer picks the shim set the Space
 * binds in - the musl set for a musl guest, the gnu `shm_sem` shim for a glibc one,
 * never crossed (ADR-0166's rule: the wrong libc's `.so` in-process is the failure).
 * A rootfs whose loader names neither gets no preload, not a guess.
 */
class GuestPreloadPolicyTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  private val spaceDir: File by lazy { tempFolder.newFolder("space-1") }
  private val rootfs: File by lazy { File(spaceDir, "guest").apply { mkdirs() } }

  private fun loader(name: String, dir: String = "lib") {
    File(rootfs, dir).mkdirs()
    File(rootfs, "$dir/$name").createNewFile()
  }

  private fun spaceShim(relative: String): File = File(spaceDir, relative).apply {
    parentFile?.mkdirs()
    createNewFile()
  }

  /** The `--bind` args the policy emits for Space-relative [paths], in the same order. */
  private fun expectedBinds(paths: List<String>): List<String> =
    paths.map { "--bind=${File(spaceDir, it).path}:${GuestPreloadPolicy.GUEST_SHIM_DIR}/${File(it).name}" }

  /** The env a launch gets: the libc row's own [rowEnv] plus `LD_PRELOAD` over [shimNames]. */
  private fun expectedPreload(shimNames: List<String>, rowEnv: Map<String, String> = emptyMap()) =
    rowEnv + mapOf("LD_PRELOAD" to shimNames.joinToString(" ") { "${GuestPreloadPolicy.GUEST_SHIM_DIR}/$it" })

  @Test
  fun aMuslGuestGetsTheMuslShimSetBoundAndPreloaded() {
    loader("ld-musl-aarch64.so.1")
    val paths = listOf("lib/libsigsys_report.so", "lib/libproc_fd_shim.so", "lib/libshm_sem_shim.so")
    paths.forEach { spaceShim(it) }

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertEquals(expectedBinds(paths), preload.prootArgs)
    assertEquals(expectedPreload(paths.map { File(it).name }), preload.env)
  }

  @Test
  fun aGnuGuestGetsTheGnuShimSetEnosysAndNothingMusl() {
    loader("ld-linux-aarch64.so.1")
    val paths = listOf(
      "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so",
      "usr/lib/aarch64-linux-gnu/liblink_shim.so",
    )
    paths.forEach { spaceShim(it) }
    spaceShim("lib/libproc_fd_shim.so") // the musl build's presence must not pull it in

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertEquals(expectedBinds(paths), preload.prootArgs)
    assertEquals(
      expectedPreload(paths.map { File(it).name }, mapOf("PROOT_SIGSYS_ENOSYS" to "1")),
      preload.env,
    )
  }

  @Test
  fun anUntypedGuestGetsNoPreload() {
    rootfs // a rootfs whose lib/ names neither loader is not one we can type

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertTrue(preload.prootArgs.isEmpty())
    assertTrue(preload.env.isEmpty())
  }

  @Test
  fun aShimAbsentFromTheSpaceIsSkippedNotBound() {
    loader("ld-musl-aarch64.so.1")
    val procFd = spaceShim("lib/libproc_fd_shim.so") // no libshm_sem_shim.so in this Space

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertEquals(
      listOf("--bind=${procFd.path}:${GuestPreloadPolicy.GUEST_SHIM_DIR}/libproc_fd_shim.so"),
      preload.prootArgs,
    )
    assertEquals(
      mapOf("LD_PRELOAD" to "${GuestPreloadPolicy.GUEST_SHIM_DIR}/libproc_fd_shim.so"),
      preload.env,
    )
  }

  /**
   * Once the gnu payload lives in the shared store the Space carries only placeholders, so the
   * glibc shims are read from `spaces/.gnu` and still bound under `/jupydroid`.
   */
  @Test
  fun aGnuGuestGetsItsShimsFromTheSharedStoreWhenTheSpaceCarriesOnlyPlaceholders() {
    loader("ld-linux-aarch64.so.1")
    val paths = listOf(
      "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so",
      "usr/lib/aarch64-linux-gnu/liblink_shim.so",
    )
    val stored = seedSharedShims(paths)

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertEquals(
      stored.map { "--bind=${it.path}:${GuestPreloadPolicy.GUEST_SHIM_DIR}/${it.name}" },
      preload.prootArgs,
    )
    assertEquals(
      expectedPreload(paths.map { File(it).name }, mapOf("PROOT_SIGSYS_ENOSYS" to "1")),
      preload.env,
    )
  }

  private fun seedSharedShims(paths: List<String>): List<File> {
    val store = SpaceGnuStore.beside(spaceDir)
    return paths.map { relative ->
      File(store.directory, relative).apply {
        parentFile?.mkdirs()
        writeText("ELF")
      }
    }
  }

  @Test
  fun aGnuLoaderUnderTheMultiarchDirStillTypesTheGuest() {
    loader("ld-linux-aarch64.so.1", dir = "lib/aarch64-linux-gnu")
    spaceShim("usr/lib/aarch64-linux-gnu/libshm_sem_shim.so")

    val preload = GuestPreloadPolicy.forGuest(rootfs, spaceDir)

    assertEquals(1, preload.prootArgs.size)
    assertTrue(preload.env["LD_PRELOAD"]!!.endsWith("/libshm_sem_shim.so"))
  }
}
