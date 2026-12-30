package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** proot's command line and the environment it reads, built once for every process a Space runs. */
class ProotCommandTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val nativeDir = File("/data/app/~~abc==/com.jupydroid.app-x==/lib/arm64")
  private val root = File("/data/data/com.jupydroid.app/files/spaces/space-1")
  private val proot = ProotCommand(nativeLibraryDir = nativeDir, root = root)

  @Test
  fun theCommandRunsUnderProotFromTheNativeLibraryDir() {
    val argv = proot.argv(listOf("/usr/bin/python3", "-c", "pass"))

    assertEquals(File(nativeDir, "libproot.so").path, argv.first())
    assertEquals(listOf("/usr/bin/python3", "-c", "pass"), argv.takeLast(3))
  }

  /**
   * `-0` is what `apk add` needs; `/dev` and `/proc` are the device's, not the image's. Bound over
   * `/dev/shm` inside them is the Space's own dir: POSIX `shm_open`/`sem_open` write ordinary
   * files there, and Android's `/dev` has no `shm` of its own to pass through.
   */
  @Test
  fun theRootIsTheSpaceAndUidZeroWithDevShmAndProcBoundThrough() {
    assertEquals(
      listOf(
        "-r", root.path, "-0", "-w", "/",
        "-b", "/dev",
        "-b", "${File(root, "dev-shm").path}:/dev/shm",
        "-b", "/proc",
        "--link2symlink",
      ),
      proot.argv(emptyList()).drop(1),
    )
  }

  /** The working directory is named inside the root, because that is the only filesystem the process sees. */
  @Test
  fun theProcessStartsInTheWorkingDirectoryItIsGivenInsideTheRoot() {
    val argv = ProotCommand(nativeDir, root, inRootWorkingDir = "/home/jupydroid").argv(emptyList())

    assertEquals("/home/jupydroid", argv[argv.indexOf("-w") + 1])
  }

  /**
   * Off unless asked for: a server's kernels must outlive nothing but the server, and they do, but a
   * bounded command must take every process it started with it when it exits.
   */
  @Test
  fun killOnExitIsAnOptionBeforeTheCommandAndOnlyWhenAsked() {
    val bounded = proot.argv(listOf("/bin/sh"), killOnExit = true)

    assertEquals(listOf(File(nativeDir, "libproot.so").path, "--kill-on-exit"), bounded.take(2))
    assertEquals(false, "--kill-on-exit" in proot.argv(listOf("/bin/sh")))
  }

  @Test
  fun theLoaderIsTheOneShippedBesideProot() {
    assertEquals(File(nativeDir, "libproot-loader.so").path, proot.environment().getValue("PROOT_LOADER"))
  }

  @Test
  fun prootKeepsItsScratchInsideTheSpace() {
    assertEquals(File(root, "tmp").path, proot.environment().getValue("PROOT_TMP_DIR"))
  }

  /**
   * The file behind a faked hard link lives in one directory of the Space's own, so a guest
   * listing shows the link alone and a tool that links a tree entry by entry never meets it
   * (`tools/proot/patches/link2symlink-l2s-dir.patch`). The extension creates the directory;
   * the app only names it, for every process the Space runs.
   */
  @Test
  fun theFilesBehindFakedHardLinksLiveInOneDirectoryUnderTheSpace() {
    val environment = proot.environment()

    assertEquals(File(root, LINK2SYMLINK_DIR).path, environment["PROOT_L2S_DIR"])
  }

  /**
   * With a shared gnu payload on the device, every process binds the store's three payload
   * paths over the Space's placeholders, binds the Space's own pip.conf over the store's
   * `opt/gnu/python/pip.conf`, and names the store read-only for proot.
   */
  @Test
  fun sharedGnuBindsThePayloadOverThePlaceholdersAndMarksTheStoreReadOnly() {
    val spaces = tempFolder.newFolder("spaces")
    val root = File(spaces, "space-1").apply { mkdirs() }
    val pipConf = writePipConf(root)
    val store = seedSharedStore(spaces)
    val command = ProotCommand(nativeLibraryDir = nativeDir, root = root, sharedGnu = store)

    assertGnuBinds(bindOptions(command), store, pipConf)
    val storeDirectory = store.directory
    assertEquals(storeDirectory.canonicalPath, command.environment()["PROOT_RO_PATHS"])
  }

  private fun writePipConf(root: File): File = File(root, GnuPipConfig.PIP_CONF_PATH).apply {
    parentFile?.mkdirs()
    writeText("[install]\nuser = true\n")
  }

  private fun seedSharedStore(spaces: File): SpaceGnuStore = SpaceGnuStore.inSpaces(spaces).also { store ->
    File(store.directory, "opt/gnu/python/bin/python3.12").apply {
      parentFile?.mkdirs()
      writeText("elf")
    }
    File(store.directory, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(store.directory, "lib/ld-linux-aarch64.so.1").apply {
      parentFile?.mkdirs()
      writeText("ld")
    }
  }

  private fun bindOptions(command: ProotCommand): List<String> {
    val argv = command.argv(listOf("/bin/sh"))
    val pairs = argv.windowed(2)
    val options = pairs.filter { it.first() == "-b" }
    return options.map { it.last() }
  }

  private fun assertGnuBinds(binds: List<String>, store: SpaceGnuStore, pipConf: File) {
    assertTrue(binds.toString(), "${storePath(store, "opt/gnu")}:/opt/gnu" in binds)
    assertTrue(binds.toString(), "${storePath(store, "usr/lib/aarch64-linux-gnu")}:/usr/lib/aarch64-linux-gnu" in binds)
    assertTrue(binds.toString(), "${storePath(store, "lib/ld-linux-aarch64.so.1")}:/lib/ld-linux-aarch64.so.1" in binds)
    assertTrue(binds.toString(), "${pipConf.path}:/opt/gnu/python/pip.conf" in binds)
  }

  private fun storePath(store: SpaceGnuStore, relative: String): String {
    val file = store.file(relative)
    return file.path
  }

  /** A Space with no shared store on disk keeps today's command line and names no read-only path. */
  @Test
  fun aSharedStoreWithoutItsInterpreterAddsNoBindsOrReadOnlyPath() {
    val spaces = tempFolder.newFolder("spaces")
    val root = File(spaces, "space-1").apply { mkdirs() }
    val emptyStore = SpaceGnuStore.inSpaces(spaces)
    val storeDirectory = emptyStore.directory
    storeDirectory.mkdirs()

    val command = ProotCommand(nativeLibraryDir = nativeDir, root = root, sharedGnu = emptyStore)
    val argv = command.argv(listOf("/bin/sh"))

    assertTrue(argv.none { "/opt/gnu" in it || "/ld-linux" in it })
    assertNull(command.environment()["PROOT_RO_PATHS"])
  }
}
