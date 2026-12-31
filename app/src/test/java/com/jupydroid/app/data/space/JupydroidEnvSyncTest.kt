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

  /** `activate` is sourced, never exec'd: the mirror holds no wrapper for it, unlike every executable. */
  @Test
  fun sync_wrapsNoActivationScript() {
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

  /**
   * A removal can land in the same filesystem timestamp tick as the mirror touch; equal
   * timestamps are no evidence the wrapper still matches the environment's `bin`.
   */
  @Test
  fun sync_removesAWrapperWhoseScriptIsGone_evenWhenTheTimestampsMatch() {
    val venv = gnuVenv()
    assertEquals(0, sync(venv).exit)
    File(venv, "bin/pip").delete()
    val mirror = File(venv, ".jupydroid/bin")
    assertTrue(File(venv, "bin").setLastModified(mirror.lastModified()))

    assertEquals(0, sync(venv).exit)

    assertFalse(File(mirror, "pip").exists())
  }

  @Test
  fun needsSync_aScriptRemovedSinceTheLastSyncNeedsOne() {
    val venv = gnuVenv()
    assertEquals(0, sync(venv).exit)
    File(venv, "bin/pip").delete()
    val mirror = File(venv, ".jupydroid/bin")
    assertTrue(File(venv, "bin").setLastModified(mirror.lastModified()))

    assertTrue("expected a removed script to need a sync", needsSync(venv))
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

  /**
   * A person who types `source .venv/bin/activate` must land where a `cd` already put them: the
   * mirror first. CPython 3.12's own activation puts `$VIRTUAL_ENV/bin` ahead of it, so an
   * environment's raw glibc console script answered the name - under the terminal's musl env,
   * which is the seccomp death ADR-0195's mirror exists to avoid.
   */
  @Test
  fun sync_makesTheOwnActivationEnterTheMirror() {
    val venv = gnuVenv()
    File(venv, "bin/activate").writeText(cpython312Activate(venv))

    assertEquals(0, sync(venv).exit)

    val path = activated(venv, "echo \"\$PATH\"").last()
    assertTrue(
      "expected the mirror ahead of the environment's own bin, got:\n$path",
      path.startsWith("${venv.path}/.jupydroid/bin:${venv.path}/bin:"),
    )
  }

  /**
   * CPython 3.12 fills `__VENV_PROMPT__` with `(.venv) ` and its template wraps that in another
   * pair, so an activated environment named itself twice. One name is what the user reads.
   */
  @Test
  fun sync_namesAnActivatedEnvironmentOnce() {
    val venv = gnuVenv()
    File(venv, "bin/activate").writeText(cpython312Activate(venv))

    assertEquals(0, sync(venv).exit)

    assertEquals("(.venv) PROMPT$ ", activated(venv, "echo \"\$PS1\"").last())
  }

  /** The hook and `sync` both enter the mirror; sourcing the activation twice must not stack it. */
  @Test
  fun sync_leavesTheActivationItAlreadyRewroteAlone() {
    val venv = gnuVenv()
    val activate = File(venv, "bin/activate").apply { writeText(cpython312Activate(venv)) }

    assertEquals(0, sync(venv).exit)
    val once = activate.readText()
    assertEquals(0, sync(venv).exit)

    assertEquals(once, activate.readText())
    val path = activated(venv, "echo \"\$PATH\"").last()
    assertTrue(path, path.startsWith("${venv.path}/.jupydroid/bin:"))
  }

  /**
   * An environment made by an APK that predates the activation rewrite: its mirror is newer than
   * its own `bin` (the old sync ran after pip), so the timestamps alone answer "current" while
   * `activate` is still CPython's own - and `ipython` resolves to the raw console script the
   * seccomp trap kills. The rewrite is part of what makes an environment current, so the helper
   * must ask for the sync the timestamps cannot see.
   */
  @Test
  fun needsSync_anEnvironmentWhoseActivationPredatesTheRewriteNeedsOne() {
    val venv = gnuVenv()
    assertEquals(0, sync(venv).exit)
    File(venv, "bin/activate").writeText(cpython312Activate(venv))

    assertTrue("expected the raw activation to need a sync", needsSync(venv))
  }

  /** The mirror's absence is the same answer: the first entry into a project syncs. */
  @Test
  fun needsSync_anEnvironmentWithNoMirrorNeedsOne() {
    assertTrue(needsSync(gnuVenv()))
  }

  /** A synced environment needs nothing, so a `cd` into it pays for no sync at all. */
  @Test
  fun needsSync_aSyncedEnvironmentNeedsNone() {
    val venv = gnuVenv()
    assertEquals(0, sync(venv).exit)

    assertFalse("expected a synced environment to be current", needsSync(venv))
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

  /**
   * CPython 3.12's `Lib/venv/scripts/common/activate`, trimmed to the lines an activation rewrites
   * or a test reads, with `venv.py`'s own substitutions: `__VENV_DIR__` and `__VENV_PROMPT__`
   * (`context.prompt = '(%s) ' % prompt`, so `(.venv) `), which the 3.12 template wraps again.
   * 3.13 writes `context.prompt` bare and its template adds the only pair.
   */
  private fun cpython312Activate(venv: File): String =
    """
    |export VIRTUAL_ENV='${venv.path}'
    |_OLD_VIRTUAL_PATH="${'$'}PATH"
    |PATH="${'$'}VIRTUAL_ENV/bin:${'$'}PATH"
    |export PATH
    |
    |VIRTUAL_ENV_PROMPT="(.venv) "
    |export VIRTUAL_ENV_PROMPT
    |
    |if [ -z "${'$'}{VIRTUAL_ENV_DISABLE_PROMPT:-}" ] ; then
    |    _OLD_VIRTUAL_PS1="${'$'}{PS1:-}"
    |    PS1="((.venv) ) ${'$'}{PS1:-}"
    |    export PS1
    |fi
    |
    |hash -r 2> /dev/null
    |
    """.trimMargin()

  /** What a shell reads after `source <venv>/bin/activate`, with the prompt the Space starts it on. */
  private fun activated(venv: File, body: String): List<String> {
    val activate = File(venv, "bin/activate")
    val builder = ProcessBuilder("sh", "-c", ". '${activate.path}'; $body")
    builder.redirectErrorStream(true)
    val environment = builder.environment()
    environment["PS1"] = "PROMPT\$ "
    val process = builder.start()
    val stream = process.inputStream
    val output = String(stream.readAllBytes(), Charsets.UTF_8)
    assertEquals(output, 0, process.waitFor())
    val lines = output.split("\n")
    return lines.filter(String::isNotEmpty)
  }

  private data class Run(val exit: Int, val output: String)

  private fun sync(venv: File): Run = run("sync", venv)

  /** `needs-sync` answers by exit code alone: 0 needs a sync, 1 is current, anything else is a fault. */
  private fun needsSync(venv: File): Boolean {
    val run = run("needs-sync", venv)
    assertTrue("expected 0 or 1 from needs-sync, got ${run.exit}:\n${run.output}", run.exit in 0..1)
    return run.exit == 0
  }

  private fun run(verb: String, venv: File): Run {
    val builder = ProcessBuilder("sh", script.path, verb, venv.path)
    builder.redirectErrorStream(true)
    val process = builder.start()
    val stream = process.inputStream
    val output = String(stream.readAllBytes(), Charsets.UTF_8)
    return Run(process.waitFor(), output)
  }
}
