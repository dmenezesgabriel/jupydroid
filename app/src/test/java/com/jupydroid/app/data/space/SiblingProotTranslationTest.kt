package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.SiblingProotRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * proot-distro invokes its `PD_PROOT_BIN` with this argv shape
 * (`commands/login/proot_cmd.py` build_proot_args @ f8abdd9957f8): `--change-id`, `--rootfs`,
 * `--cwd`, the /dev,/proc,/sys baseline binds, then in-image binds and the guest command.
 */
class SiblingProotTranslationTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val spaceDir: File get() = tempFolder.root
  private val rootfsDir: File get() =
    File(spaceDir, "home/jupydroid/.proot-distro/installed-rootfs/alpine").apply { mkdirs() }
  private val guestCwd = "/home/jupydroid/.proot-distro/installed-rootfs/alpine"

  /** The argv shape pd hands `PD_PROOT_BIN` for `pd login` - options first, guest command last. */
  private val pdLoginArgv
    get() = listOf(
      "--change-id=0:0", "--rootfs=.", "--cwd=/",
      "--bind=/dev", "--bind=/proc", "--bind=/sys", "--bind=$guestCwd/.shm:/dev/shm",
      "/bin/sh", "-c", "echo hi",
    )

  private fun request(argv: List<String>, cwd: String = guestCwd) =
    SiblingSpawnRequest(argv = argv, cwd = cwd, env = mapOf("HOME" to "/root"), pty = false)

  private fun refusal(argv: List<String>): SiblingProotRefusal = runCatching {
    SiblingProotTranslation.toLaunch(request(argv), spaceDir, null)
  }.exceptionOrNull() as SiblingProotRefusal

  /** Creates [relative] as an empty file under [dir], parent dirs included. */
  private fun touch(dir: File, relative: String): File = File(dir, relative).apply {
    parentFile?.mkdirs()
    createNewFile()
  }

  @Test
  fun pdLoginArgvBecomesAHostSideLaunch() {
    rootfsDir
    val shmDir = File(rootfsDir, ".shm").apply { mkdirs() }

    val launch = SiblingProotTranslation.toLaunch(request(pdLoginArgv), spaceDir, null)

    assertEquals(rootfsDir.path, launch.rootfsPath)
    assertEquals(listOf("/bin/sh", "-c", "echo hi"), launch.command)
    // /dev,/proc,/sys bind real host paths; the in-image source translates to its host dir.
    assertTrue(launch.prootArgs.containsAll(listOf("--bind=/dev", "--bind=/proc", "--bind=/sys", "--cwd=/")))
    assertTrue("${launch.prootArgs}", launch.prootArgs.contains("--bind=${shmDir.path}:/dev/shm"))
    assertEquals("--change-id=0:0", launch.prootArgs.first())
    assertEquals(mapOf("HOME" to "/root"), launch.env)
  }

  @Test
  fun anAbsoluteInRootRootfsTranslatesToTheHost() {
    rootfsDir

    val launch = SiblingProotTranslation.toLaunch(
      request(listOf("--rootfs=$guestCwd", "--cwd=/", "/bin/true")),
      spaceDir,
      null,
    )

    assertEquals(rootfsDir.path, launch.rootfsPath)
    assertTrue(
      "rootfs must not stay in prootArgs: ${launch.prootArgs}",
      launch.prootArgs.none { it.startsWith("--rootfs") },
    )
  }

  @Test
  fun theSeparateArgumentFormsParseTheSame() {
    rootfsDir

    val launch = SiblingProotTranslation.toLaunch(
      request(listOf("-r", guestCwd, "-w", "/", "-b", "/dev", "-i", "0:0", "/bin/true")),
      spaceDir,
      null,
    )

    assertEquals(rootfsDir.path, launch.rootfsPath)
    assertTrue(launch.prootArgs.containsAll(listOf("-w", "/", "-b", "/dev", "-i", "0:0")))
    assertEquals(listOf("/bin/true"), launch.command)
  }

  @Test
  fun aRootfsOutsideTheSpaceIsRefused() {
    val e = refusal(listOf("--rootfs=/../outside", "/bin/true"))

    assertTrue("$e", e.message!!.contains("/../outside"))
  }

  @Test
  fun aRootfsThatIsNotThereIsRefusedWithItsInRootName() {
    val e = refusal(listOf("--rootfs=/home/jupydroid/no-such-distro", "/bin/true"))

    assertTrue("$e", e.message!!.contains("/home/jupydroid/no-such-distro"))
  }

  @Test
  fun portRedirectionIsRefusedWithWhatWasAsked() {
    val e = refusal(listOf("--rootfs=.", "-p", "/bin/true"))

    assertTrue("$e", e.message!!.contains("-p"))
  }

  @Test
  fun aFlagTheServiceNeverTranslatedIsRefusedByName() {
    val e = refusal(listOf("--rootfs=.", "--qemu=qemu-aarch64", "/bin/true"))

    assertTrue("$e", e.message!!.contains("--qemu=qemu-aarch64"))
  }

  @Test
  fun aBindSourceEscapingTheSpaceIsRefused() {
    rootfsDir
    val e = refusal(listOf("--rootfs=.", "--bind=/../../etc/passwd:/etc/passwd", "/bin/true"))

    assertTrue("$e", e.message!!.contains("/../../etc/passwd"))
  }

  @Test
  fun aBindSourceMissingFromTheSpaceIsRefused() {
    rootfsDir
    val e = refusal(listOf("--rootfs=.", "--bind=/nope:/opt", "/bin/true"))

    assertTrue("$e", e.message!!.contains("/nope"))
  }

  @Test
  fun thePtySlavePathCarriesThrough() {
    rootfsDir

    val launch = SiblingProotTranslation.toLaunch(
      request(listOf("--rootfs=.", "/bin/sh")),
      spaceDir,
      "/dev/pts/3",
    )

    assertEquals("/dev/pts/3", launch.ptySlavePath)
  }

  @Test
  fun killOnExitIsAlwaysInTheSpawnedArgv() {
    rootfsDir

    val launch = SiblingProotTranslation.toLaunch(request(listOf("--rootfs=.", "/bin/true")), spaceDir, null)

    assertTrue(launch.prootArgs.contains("--kill-on-exit"))
  }

  /** [GuestPreloadPolicy]'s binds and preload land in the one launch every guest path shares. */
  @Test
  fun aMuslGuestIsBoundAndPreloadedWithTheSpacesShims() {
    File(rootfsDir, ".shm").mkdirs()
    touch(rootfsDir, "lib/ld-musl-aarch64.so.1")
    val procFd = touch(spaceDir, "lib/libproc_fd_shim.so")
    val shmSem = touch(spaceDir, "lib/libshm_sem_shim.so")

    val launch = SiblingProotTranslation.toLaunch(request(pdLoginArgv), spaceDir, null)

    val shimDir = GuestPreloadPolicy.GUEST_SHIM_DIR
    assertTrue(launch.prootArgs.contains("--bind=${procFd.path}:$shimDir/libproc_fd_shim.so"))
    assertTrue(launch.prootArgs.contains("--bind=${shmSem.path}:$shimDir/libshm_sem_shim.so"))
    assertEquals("$shimDir/libproc_fd_shim.so $shimDir/libshm_sem_shim.so", launch.env["LD_PRELOAD"])
    assertEquals("/root", launch.env["HOME"]) // the request's env survives beside the policy's
  }

  /**
   * A proot-distro guest gets the shared store's gnu shims through [GuestPreloadPolicy], so its
   * sibling proot must name the store read-only too or one distro could edit every Space's shims.
   */
  @Test
  fun aGnuGuestInAProotDistroGetsTheSharedStoreReadOnlyToo() {
    val spaces = tempFolder.newFolder("spaces")
    val space = File(spaces, "space-1").apply { mkdirs() }
    val distroRootfs = File(space, guestCwd.removePrefix("/")).apply { mkdirs() }
    File(distroRootfs, ".shm").mkdirs()
    touch(distroRootfs, "lib/ld-linux-aarch64.so.1")
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, "opt/gnu/python/bin/python3.12").apply {
      parentFile?.mkdirs()
      writeText("elf")
    }
    val shim = touch(store.directory, "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so")

    val launch = SiblingProotTranslation.toLaunch(request(pdLoginArgv), space, null)

    val storeDirectory = store.directory
    val env = launch.env
    val prootArgs = launch.prootArgs
    assertEquals(storeDirectory.canonicalPath, env[SpaceGnuStore.READ_ONLY_PATHS_VARIABLE])
    assertTrue(env.toString(), shim.name in env["LD_PRELOAD"].orEmpty())
    val bind = "--bind=${shim.path}:${GuestPreloadPolicy.GUEST_SHIM_DIR}/${shim.name}"
    assertTrue(prootArgs.toString(), bind in prootArgs)
  }

  @Test
  fun anUntypedGuestKeepsTheRequestEnvUntouched() {
    File(rootfsDir, ".shm").mkdirs() // no loader in its lib/ - no preload the policy can justify

    val launch = SiblingProotTranslation.toLaunch(request(pdLoginArgv), spaceDir, null)

    assertEquals(mapOf("HOME" to "/root"), launch.env)
  }
}
