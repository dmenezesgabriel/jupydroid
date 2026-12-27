package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The command line itself: the image's own interpreter runs under proot with the Space as
 * `/` (ADR-0073), starting in the workspace inside the root, and proot gets the loader the
 * app ships.
 *
 * Split out of `SpaceRuntimeTest` once that file crossed the 500-line file-length gate.
 */
class SpaceRuntimeCommandTest : SpaceRuntimeFixture() {
  @Test
  fun command_runsTheImagesOwnInterpreterUnderProot() {
    val command = runtime.command("-c", "print(1)")

    assertEquals(File(nativeDir, ProotCommand.PROOT).path, command.first())
    assertEquals(listOf(SPACE_INTERPRETER, "-c", "print(1)"), command.takeLast(3))
  }

  /** A Space's root is its own directory, `base` included: no Space reads another's system. */
  @Test
  fun command_makesTheSpaceItselfTheRoot() {
    assertEquals(spaceDir.path, rootOf(userSpaceRuntime.command()))
    assertEquals(baseDir.path, rootOf(runtime.command()))
  }

  /**
   * The workspace is where a process starts, which is what a terminal inherits when its `POST`
   * names no cwd (`terminado/management.py:225-232`).
   */
  @Test
  fun command_startsInTheWorkspaceInsideTheRoot() {
    val command = runtime.command()

    assertEquals("/home/jupydroid", command[command.indexOf("-w") + 1])
  }

  /**
   * Console scripts are not Python source: `/usr/bin/pylsp` is a `#!` script proot execs as the
   * kernel would. Running one through [SpaceRuntime.command] would produce `python3 <path>` - so the
   * direct-exec builder must not prepend the interpreter, while keeping the same environment
   * [SpaceRuntime.processBuilder] carries.
   */
  @Test
  fun execProcessBuilder_execsTheProgramDirectlyUnderProot() {
    val builder = runtime.execProcessBuilder(listOf(SPACE_PYLSP, "--version"))

    assertEquals(listOf(SPACE_PYLSP, "--version"), builder.command().takeLast(2))
    assertFalse(builder.command().contains(SPACE_INTERPRETER))
    assertEquals(SPACE_SHELL, builder.environment()["SHELL"])
  }

  /** What proot itself reads reaches it, beside what the process it runs reads. */
  @Test
  fun processBuilder_givesProotItsLoader() {
    val env = runtime.processBuilder(listOf("-c", "pass")).environment()

    assertEquals(File(nativeDir, ProotCommand.PROOT_LOADER).path, env["PROOT_LOADER"])
  }

  /**
   * When a shared gnu store sits beside the Spaces, every Space process binds it and names the
   * store read-only for proot, so no Space can write into the layer another Space reads.
   */
  @Test
  fun processBuilder_bindsTheSharedGnuStoreAndNamesItReadOnly() {
    val spaces = tempFolder.newFolder("spaces")
    val spaceDir = File(spaces, "space-1").apply { mkdirs() }
    val store = seedSharedGnuStore(spaces)
    seedSpacePipConf(spaceDir)
    val builder = SpaceRuntime(spaceDir = spaceDir, nativeLibraryDir = nativeDir)
      .processBuilder(listOf("-c", "pass"))

    val command = builder.command()
    val storeOpt = store.file("opt/gnu")
    val storeDirectory = store.directory
    assertTrue(command.toString(), "${storeOpt.path}:/opt/gnu" in command)
    assertEquals(storeDirectory.canonicalPath, builder.environment()["PROOT_RO_PATHS"])
  }

  private fun seedSharedGnuStore(spaces: File): SpaceGnuStore {
    val store = SpaceGnuStore.inSpaces(spaces)
    File(store.directory, "opt/gnu/python/bin/python3.12").apply {
      parentFile?.mkdirs()
      writeText("elf")
    }
    File(store.directory, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(store.directory, "lib/ld-linux-aarch64.so.1").apply {
      parentFile?.mkdirs()
      writeText("ld")
    }
    return store
  }

  private fun seedSpacePipConf(spaceDir: File) {
    File(spaceDir, GnuPipConfig.PIP_CONF_PATH).apply {
      parentFile?.mkdirs()
      writeText("[install]\nuser = true\n")
    }
  }
}
