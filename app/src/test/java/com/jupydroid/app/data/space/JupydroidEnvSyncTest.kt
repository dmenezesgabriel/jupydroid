package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * `jupydroid-env sync <venv>`: the wrappers a project's environment is activated through.
 *
 * A project `.venv` is gnu, and its executables cannot be put on `PATH` as they are - ADR-0182
 * measured the musl preloads entering a glibc process and the musl user base shadowing the gnu
 * one. Each executable gets a same-named `#!/bin/sh` wrapper under the environment's
 * `.jupydroid/bin` that execs it under the glibc half of the split (`SpaceKernelSpec.gnuKernelEnv`),
 * so the activation is the wrapper dir on `PATH` and nothing else.
 *
 * The script is the image's own POSIX shell script, run here with the host's `sh` against a
 * throwaway environment: wrapper generation needs no Space.
 */
class JupydroidEnvSyncTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val script = File("src/main/assets/space-tools/jupydroid-env.sh").absoluteFile

  @Test
  fun sync_wrapsEveryExecutableUnderTheGnuHalf() {
    val venv = gnuVenv()

    val run = sync(venv)

    assertEquals(run.output, 0, run.exit)
    val wrapper = File(venv, ".jupydroid/bin/pip")
    assertTrue("expected a wrapper at $wrapper", wrapper.isFile)
    assertTrue("expected the wrapper to be executable", wrapper.canExecute())
    val text = wrapper.readText()
    assertTrue(text, text.startsWith("#!/bin/sh"))
    listOf("PYTHONFAULTHANDLER=1", "PYTHONUSERBASE=/pkgs-gnu", "PROOT_SIGSYS_ENOSYS=1").forEach {
      assertTrue("expected '$it' in:\n$text", text.contains(it))
    }
    assertTrue(
      "expected the environment's own bin first on PATH:\n$text",
      text.contains("PATH='${venv.path}/bin':\"\$PATH\""),
    )
    assertTrue("expected the real script exec'd:\n$text", text.contains("'${venv.path}/bin/pip' \"\$@\""))
  }

  /** The venv's `activate` scripts are sourced, never exec'd; wrapping them would shadow names for nothing. */
  @Test
  fun sync_leavesTheShellActivationScriptsAlone() {
    val venv = gnuVenv()

    assertEquals(0, sync(venv).exit)

    assertFalse(File(venv, ".jupydroid/bin/activate").exists())
    assertFalse(File(venv, ".jupydroid/bin/activate.csh").exists())
  }

  /** A script the environment no longer has must not answer from the wrapper dir for ever. */
  @Test
  fun sync_removesAWrapperWhoseScriptIsGone() {
    val venv = gnuVenv()
    assertEquals(0, sync(venv).exit)
    File(venv, "bin/pip").delete()

    assertEquals(0, sync(venv).exit)

    assertFalse(File(venv, ".jupydroid/bin/pip").exists())
  }

  /** A musl venv already inherits the terminal's env; wrapping it with the gnu half would break it. */
  @Test
  fun sync_refusesAnEnvironmentJupydroidEnvDidNotMake() {
    val venv = File(tempFolder.root, "hello/.venv").apply { mkdirs() }
    File(venv, "pyvenv.cfg").writeText("home = /usr/bin\nexecutable = /usr/bin/python3.12\n")
    File(venv, "bin").mkdirs()
    File(venv, "bin/python3").writeText("#!/bin/sh\n")
    File(venv, "bin/python3").setExecutable(true)

    val (exit, output) = sync(venv)

    assertTrue("expected a refusal, got exit $exit", exit != 0)
    assertTrue(output, output.contains("${venv.path}"))
    assertTrue(output, output.contains("/opt/gnu"))
  }

  /** A directory that is not a Python environment at all: refused by the path it was given. */
  @Test
  fun sync_refusesADirectoryWithoutAPyvenvConfig() {
    val venv = File(tempFolder.root, "hello/.venv").apply { mkdirs() }
    File(venv, "bin").mkdirs()

    val (exit, output) = sync(venv)

    assertTrue("expected a refusal, got exit $exit", exit != 0)
    assertTrue(output, output.contains("'${venv.path}'"))
    assertTrue(output, output.contains("pyvenv.cfg"))
  }

  /** A gnu environment on the host: `pyvenv.cfg` names the payload, `bin/` holds a pip and an activate. */
  private fun gnuVenv(): File {
    val venv = File(tempFolder.root, "hello/.venv").apply { mkdirs() }
    File(venv, "pyvenv.cfg").writeText(
      "home = /opt/gnu/python/bin\nexecutable = /opt/gnu/python/bin/python3.12\n",
    )
    File(venv, "bin").mkdirs()
    listOf("pip", "python").forEach { name ->
      val script = File(venv, "bin/$name").apply { writeText("#!/bin/sh\necho $name\n") }
      script.setExecutable(true)
    }
    File(venv, "bin/activate").writeText("# sourced, not exec'd\n")
    File(venv, "bin/activate.csh").writeText("# sourced, not exec'd\n")
    return venv
  }

  private data class Run(val exit: Int, val output: String)

  private fun sync(venv: File): Run {
    val builder = ProcessBuilder("sh", script.path, "sync", venv.path)
    builder.redirectErrorStream(true)
    val process = builder.start()
    val stream = process.inputStream
    val output = String(stream.readAllBytes(), Charsets.UTF_8)
    return Run(process.waitFor(), output)
  }
}
