package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.DERIVED_VARIABLE_NAMES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/**
 * What every Space process is given beside the derived names: the Space's own variables, the
 * names derived from them, and the directories both process builders hand the child.
 */
class SpaceRuntimeTest : SpaceRuntimeFixture() {
  /**
   * The environment and [SpaceDirs.ensure] name the same directories, so a process can never be
   * pointed at a writable dir the Space's first launch did not provision.
   */
  @Test
  fun environment_namesTheDirsSpaceDirsProvisions() {
    val env = userSpaceRuntime.environment()
    val dirs = SpaceDirs(spaceDir)

    assertEquals(dirs.inRoot(dirs.workspace), env["HOME"])
    assertEquals(dirs.inRoot(dirs.tmp), env["TMPDIR"])
    assertEquals(dirs.inRoot(dirs.pkgs), env["PYTHONUSERBASE"])
    assertEquals(dirs.inRoot(dirs.runtime), env["JUPYTER_RUNTIME_DIR"])
  }

  /**
   * One runtime dir per Space, set on *every* process rather than only the server: kernel
   * connection files, `jupyter --runtime-dir` and the app-side `JupyterRuntimeFile` poll all agree
   * on where a Space's server is. Inside the root it is `/run`; the app reads it at `<space>/run`.
   */
  @Test
  fun processBuilder_givesTheChildTheSpacesRuntimeDirectory() {
    val env = userSpaceRuntime.processBuilder(listOf("-c", "pass")).environment()

    assertEquals("/run", env["JUPYTER_RUNTIME_DIR"])
  }

  @Test
  fun execProcessBuilder_givesTheChildTheSpacesRuntimeDirectory() {
    val env = userSpaceRuntime.execProcessBuilder(listOf(SPACE_SHELL, "-c", "pass")).environment()

    assertEquals("/run", env["JUPYTER_RUNTIME_DIR"])
  }

  /** A caller's extra environment (an isolated restore scratch) wins over the derived defaults. */
  @Test
  fun processBuilderLetsExtraEnvironmentOverrideDerivedAndProotDefaults() {
    val builder = userSpaceRuntime.execProcessBuilder(
      listOf(SPACE_SHELL, "-c", "pass"),
      extraEnv = mapOf("TMPDIR" to "/restore-tmp", "PROOT_TMP_DIR" to "/host/restore-tmp"),
    )
    val env = builder.environment()

    assertEquals("/restore-tmp", env["TMPDIR"])
    assertEquals("/host/restore-tmp", env["PROOT_TMP_DIR"])
  }

  /** A Space's own variables reach both kinds of process, beside the derived set. */
  @Test
  fun bothProcessBuildersGiveTheChildTheSpacesOwnVariables() {
    val runtime = SpaceRuntime(spaceDir, nativeDir, variables = mapOf("GREETING" to "hello"))

    assertEquals("hello", runtime.processBuilder(listOf("-c", "pass")).environment()["GREETING"])
    assertEquals("hello", runtime.execProcessBuilder(listOf(SPACE_PYLSP)).environment()["GREETING"])
    assertEquals("/run", runtime.processBuilder(listOf("-c", "pass")).environment()["JUPYTER_RUNTIME_DIR"])
  }

  /**
   * The person's variables lie *under* the derived set: should a derived name ever get past the
   * port's refusal, the Space's own `HOME` still wins, because a `HOME` that disagrees with the disk
   * breaks the Space (ADR-0072).
   */
  @Test
  fun aDerivedNameAmongTheSpacesVariablesLosesToTheDerivedValue() {
    val runtime = SpaceRuntime(spaceDir, nativeDir, variables = mapOf("HOME" to "/tmp", "PROOT_LOADER" to "/x"))

    val env = runtime.processBuilder(listOf("-c", "pass")).environment()

    assertEquals(SpaceDirs(spaceDir).let { it.inRoot(it.workspace) }, env["HOME"])
    assertEquals(File(nativeDir, ProotCommand.PROOT_LOADER).path, env["PROOT_LOADER"])
  }

  /**
   * The names the Settings dialog refuses are exactly the names a process is given, on a rootfs
   * carrying every preload with nameservers reported - so a variable added here without being
   * locked, or locked without being set, fails. The kernel's spec env is the one place a name is
   * set that [SpaceRuntime.environment] does not carry: the glibc kernel's `PROOT_SIGSYS_ENOSYS`
   * reaches it through kernel.json, not the server's environment (ADR-0166).
   */
  @Test
  fun derivedVariableNamesAreExactlyWhatEveryProcessIsGiven() {
    val everyPreload = spaceWith("lib/libsigsys_report.so").apply {
      listOf("lib/libproc_fd_shim.so", "lib/libmusl_at_shim.so", "lib/libgetaddrinfo_shim.so")
        .forEach { File(this, it).writeText("ELF") }
    }
    val runtime = SpaceRuntime(everyPreload, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8") })

    assertEquals(
      DERIVED_VARIABLE_NAMES,
      runtime.processBuilder(listOf("-c", "pass")).environment().keys + SpaceKernelSpec.DEFAULT_KERNEL_ENV.keys,
    )
  }

  /**
   * `docker` and the `pd`/`proot-distro` escape hatch resolve proot through PD_PROOT_BIN,
   * which must name the app's shim or a direct `pd` call dies PATH-searching for `proot`
   * (`app/src/main/assets/space-tools/docker_pd.py` sets the same for `docker`).
   */
  @Test
  fun environment_pointsProotDistroAtTheAppsProotShim() {
    assertEquals("/usr/local/bin/jupydroid-proot", runtime.environment()["PD_PROOT_BIN"])
  }

  /**
   * Python's `webbrowser` is pointed at the Colab CLI's helper only in a Space that installed it:
   * a never-installed Space carries neither the helper nor a `BROWSER` override of its own.
   */
  @Test
  fun browserHelperIsExportedOnlyWhenTheInstallScriptWroteIt() {
    val withHelper = spaceWith("usr/local/bin/jupydroid-open-url")
    val installed = SpaceRuntime(withHelper, nativeDir)

    assertEquals("/usr/local/bin/jupydroid-open-url", installed.environment()["BROWSER"])
    assertNull(runtime.environment()["BROWSER"])
  }
}
