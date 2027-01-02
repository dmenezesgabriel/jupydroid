package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.DEFAULT_IDLE_SHUTDOWN_MINUTES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The environment a Space process reads: home and tmp inside the root, the kernel the
 * notebook starts, the PATH it resolves against, the shell the server pins for terminals,
 * and the pip configuration that grounds an install in the Space's own user base.
 *
 * Split out of `SpaceRuntimeTest` once that file crossed the 500-line file-length gate.
 */
class SpaceRuntimeEnvironmentTest : SpaceRuntimeFixture() {
  @Test
  fun environment_placesHomeAndTmpInsideTheRoot() {
    val env = runtime.environment()

    assertEquals("/home/jupydroid", env["HOME"])
    assertEquals("/tmp", env["TMPDIR"])
  }

  /**
   * An interactive `sh` reads `ENV` and nothing else when it is not a login shell; the file names
   * the project-environment hook a Space start installs, which is how a terminal's `cd` reaches it.
   */
  @Test
  fun environment_sourcesTheProjectHookForAnInteractiveShell() {
    assertEquals("/usr/local/share/jupydroid/project-env.sh", runtime.environment()["ENV"])
  }

  /**
   * The bare-`pip` notice is only truthful while the notebook's kernel is not the terminal's own
   * interpreter: a Space whose default kernelspec runs `/usr/bin/python3` installs for itself with
   * bare pip, and the terminal must say nothing.
   */
  @Test
  fun environment_saysWhetherTheDefaultKernelsInterpreterIsGnu() {
    val gnu = spaceWithKernel("python3", "/opt/gnu/python/bin/python3.12")
    val musl = spaceWithKernel("musl", "/usr/bin/python3.12")

    assertEquals("1", SpaceRuntime(gnu, nativeDir).environment()["JUPYDROID_DEFAULT_KERNEL_IS_GNU"])
    assertEquals(
      "0",
      SpaceRuntime(musl, nativeDir, defaultKernel = "musl").environment()["JUPYDROID_DEFAULT_KERNEL_IS_GNU"],
    )
  }

  /**
   * The kernel a Space's notebooks start by default, on every process: the terminal's
   * `jupydroid-env pip` reads it to install for the interpreter the notebooks run on. The server
   * receives the same value as a CLI argument (`JupyterServerLauncher`), which no child sees, so
   * the environment is how a terminal can answer it.
   */
  @Test
  fun environment_namesTheKernelASpacesNotebooksStart() {
    assertEquals("python3", runtime.environment()["JUPYDROID_DEFAULT_KERNEL"])
  }

  /**
   * A Space whose settings store another kernel names the stored one **only while its spec is on
   * disk**, `SHELL`'s rule: a spec deleted since falls back to `python3`, so the verb never installs
   * for a kernel nothing can start.
   */
  @Test
  fun environment_resolvesTheStoredKernelAgainstTheSpecsOnDisk() {
    val dir = tempFolder.newFolder("space-with-a-default")
    val specDir = tempFolder.newFolder("space-with-a-default", "usr", "local", "share", "jupyter", "kernels", "stats")
    File(specDir, "kernel.json").writeText(
      """{"argv": ["/opt/gnu/python/bin/python3.12", "-m", "jupydroid_kernel"], "display_name": "Python (stats)"}""",
    )

    val holding = SpaceRuntime(dir, nativeDir, defaultKernel = "stats")
    val fallenBack = SpaceRuntime(dir, nativeDir, defaultKernel = "deleted")

    assertEquals("stats", holding.environment()["JUPYDROID_DEFAULT_KERNEL"])
    assertEquals("python3", fallenBack.environment()["JUPYDROID_DEFAULT_KERNEL"])
  }

  /**
   * Nothing a Space process is handed may name a host path: proot would translate it into the root,
   * where it does not exist. This is also what retires `PYTHONHOME`, `LD_LIBRARY_PATH` and
   * `JUPYDROID_SPACE_ROOT`, which existed only because the image was not mounted at `/`.
   */
  @Test
  fun environment_namesNothingOutsideTheRoot() {
    val env = SpaceRuntime(spaceWithHandler(), nativeDir).environment()

    assertTrue("a host path leaked into $env", env.values.none { "/data/" in it || tempFolder.root.path in it })
    assertFalse(env.keys.any { it in setOf("PYTHONHOME", "LD_LIBRARY_PATH", "JUPYDROID_SPACE_ROOT") })
  }

  /**
   * Android's own PATH would leak toybox into the Space; the image supplies its own. `/gnu-bin`
   * trails `/pkgs/bin`: the bridge's gnu-script wrappers live there, and a musl-side install still
   * shadows a gnu one with the same name ([SpaceDirs.gnuBin]).
   */
  @Test
  fun environment_confinesPathToTheImage() {
    assertEquals(
      "/pkgs/bin:/gnu-bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
      runtime.environment()["PATH"],
    )
  }

  /**
   * `SHELL` names the Space's shell, and it is load-bearing rather than tidy.
   *
   * A cell's capture escape - `files = !ls` - reaches `IPython/utils/_process_common.py:86-90`,
   * which passes it as `Popen(executable=...)`. It is also what `jupyter_server_terminals` consults
   * before falling back to `which("sh")`, and what pexpect resolves for the printing escape - so one
   * setting decides the shell for all three, and it is the one the server pins for terminals.
   */
  @Test
  fun environment_namesTheShellTheServerPinsForTerminals() {
    assertEquals(SPACE_SHELL, runtime.environment()["SHELL"])
    assertTrue(
      jupyterServerArguments(
        JupyterServerLaunch("/home/jupydroid", "t", DEFAULT_IDLE_SHUTDOWN_MINUTES),
        debuggable = true,
      ).any {
        "[\"$SPACE_SHELL\"]" in it
      },
    )
  }

  /**
   * The pick the Space's settings stored reaches `SHELL` when its binary is on the disk - the
   * `sh` default's resolution is the fallback below, exercised every time nothing was picked.
   */
  @Test
  fun environment_namesThePickedShellWhenTheDiskHasIt() {
    val installed = spaceWith("bin/zsh")
    val runtime = SpaceRuntime(installed, nativeDir, terminalShell = "zsh")

    assertEquals("/bin/zsh", runtime.environment()["SHELL"])
    assertEquals("zsh", runtime.terminalShell.id)
  }

  /** A stored pick `apk del` removed falls back to `sh` rather than exec a binary that is not there. */
  @Test
  fun environment_fallsBackToShWhenThePickedShellIsNotOnTheDisk() {
    val runtime = SpaceRuntime(tempFolder.newFolder("space-no-shell"), nativeDir, terminalShell = "zsh")

    assertEquals("/bin/sh", runtime.environment()["SHELL"])
  }

  /** An id the catalog does not hold resolves the same as a missing binary: `sh`. */
  @Test
  fun environment_fallsBackToShForAnIdTheCatalogDoesNotHold() {
    val installed = spaceWith("bin/zsh")
    val runtime = SpaceRuntime(installed, nativeDir, terminalShell = "fish")

    assertEquals("/bin/sh", runtime.environment()["SHELL"])
  }

  /**
   * PEP 668's answer for this interpreter: installs ground in the Space's own user base,
   * not the image's site-packages. Measured on-device: bare `pip install` is
   * refused by `EXTERNALLY-MANAGED` even with `--user`; with `PYTHONUSERBASE` + `PIP_USER`
   * + `PIP_BREAK_SYSTEM_PACKAGES` the same command lands under `pkgs/` and imports from there.
   */
  @Test
  fun environment_groundsPipInstallsInTheSpacesOwnUserBase() {
    assertEquals("/pkgs", runtime.environment()["PYTHONUSERBASE"])
  }

  /**
   * Two of the flags the unflagged command stands in for, true of every pip in the Space:
   * `--only-binary=:all:` (never start compiling under a phone) and `--break-system-packages`
   * (the marker is Alpine's, and the user base is the managed answer - verified on-device,
   * where `--user` alone is still refused).
   */
  @Test
  fun environment_makesBinaryAndMarkerTolerantThePipDefaults() {
    val env = runtime.environment()

    assertEquals(":all:", env["PIP_ONLY_BINARY"])
    assertEquals("1", env["PIP_BREAK_SYSTEM_PACKAGES"])
  }

  /**
   * `--user` is not in the environment: a venv's pip refuses it ("User site-packages are not
   * visible in this virtualenv"), so it lives in base's own `usr/pip.conf` ([SpacePipConfig]),
   * which a venv's pip never reads.
   */
  @Test
  fun environment_leavesPipUserToBasesOwnPipConf() {
    assertFalse(runtime.environment().containsKey("PIP_USER"))
  }
}
