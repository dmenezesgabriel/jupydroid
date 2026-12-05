package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * A `%pip` cell installs its console scripts into `pkgs-gnu/bin` under the glibc interpreter's
 * shebang, but the terminal's PATH is the musl side's - so each script gets a same-named
 * `#!/bin/sh` wrapper in `gnu-bin` that execs it under the glibc half of the env split
 * (ADR-0166). The env is generated from [SpaceKernelSpec.DEFAULT_KERNEL_ENV] so the kernelspec,
 * `jupydroid-env.sh` and these wrappers cannot drift apart.
 */
class GnuConsoleScriptBridgeTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val spaceDir get() = tempFolder.root
  private val gnuBinDir get() = File(spaceDir, "pkgs-gnu/bin")
  private val mirrorDir get() = File(spaceDir, "gnu-bin")

  @Test
  fun sync_mirrorsEveryRegularFileInGnuBinAsAnExecutableWrapper() = runTest {
    scriptInGnuBin("streamlit")
    scriptInGnuBin("flask")

    bridge().sync()

    listOf("streamlit", "flask").forEach { name ->
      val wrapper = File(mirrorDir, name)
      assertTrue("expected wrapper $wrapper", wrapper.isFile)
      assertTrue(wrapper.canExecute())
      val text = wrapper.readText()
      assertTrue(text, text.startsWith("#!/bin/sh"))
      assertTrue(text, text.contains(MARKER))
      assertTrue(text, text.contains("'/pkgs-gnu/bin/$name' \"\$@\""))
    }
  }

  /** The wrapper is the third writer of the gnu env; a fourth must not appear beside it. */
  @Test
  fun sync_pinsTheWrapperEnvironmentToTheGnuKernelEnv() = runTest {
    scriptInGnuBin("uvicorn")

    bridge().sync()

    val text = File(mirrorDir, "uvicorn").readText()
    SpaceKernelSpec.gnuKernelEnv(spaceDir).forEach { (name, value) ->
      assertTrue(text, text.contains("$name=$value"))
    }
    SpaceKernelSpec.gnuKernelEnv(spaceDir).keys.forEach { name ->
      assertTrue(text, text.contains("$name="))
    }
  }

  /** Where the payload carries the shm-sem interposer, a wrapper execs the script preloading it. */
  @Test
  fun sync_writesTheShmSemPreloadIntoTheWrapperWhereThePayloadCarriesIt() = runTest {
    File(spaceDir, "usr/lib/aarch64-linux-gnu").mkdirs()
    File(spaceDir, "usr/lib/aarch64-linux-gnu/libshm_sem_shim.so").writeText("ELF")
    scriptInGnuBin("gradio")

    bridge().sync()

    val text = File(mirrorDir, "gradio").readText()
    assertTrue(text, text.contains("'LD_PRELOAD=/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so'"))
  }

  @Test
  fun sync_skipsWhatIsNotARegularFile() = runTest {
    File(gnuBinDir, "__pycache__").mkdirs()
    scriptInGnuBin("gradio")

    bridge().sync()

    assertEquals(listOf("gradio"), mirrorDir.list()!!.toList())
  }

  @Test
  fun sync_toleratesAGnuBinThatDoesNotExistYet() = runTest {
    bridge().sync()

    assertTrue(mirrorDir.isDirectory)
    assertEquals(emptyList<String>(), mirrorDir.list()!!.toList())
  }

  /** An uninstall or upgrade removes the source; the mirror must not keep answering for it. */
  @Test
  fun sync_removesAWrapperWhoseScriptIsGone() = runTest {
    scriptInGnuBin("stale")
    scriptInGnuBin("kept")
    bridge().sync()
    check(File(gnuBinDir, "stale").delete())

    bridge().sync()

    assertFalse(File(mirrorDir, "stale").exists())
    assertTrue(File(mirrorDir, "kept").isFile)
  }

  /** Only files bearing the marker are the bridge's; a foreign file in the dir is left alone. */
  @Test
  fun sync_removesOnlyItsOwnWrappers() = runTest {
    scriptInGnuBin("kept")
    bridge().sync()
    check(File(gnuBinDir, "kept").delete())
    val foreign = File(mirrorDir, "mine").apply { writeText("#!/bin/sh\necho mine\n") }

    bridge().sync()

    assertFalse(File(mirrorDir, "kept").exists())
    assertEquals("#!/bin/sh\necho mine\n", foreign.readText())
  }

  private fun bridge(): GnuConsoleScriptBridge = GnuConsoleScriptBridge(SpaceDirs(spaceDir))

  private fun scriptInGnuBin(name: String): File = File(gnuBinDir, name).apply {
    parentFile!!.mkdirs()
    writeText("#!/opt/gnu/python/bin/python3.12\n# -*- script -*-\n")
    Files.setPosixFilePermissions(toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))
  }

  private companion object {
    const val MARKER = "# jupydroid gnu console-script bridge"
  }
}
