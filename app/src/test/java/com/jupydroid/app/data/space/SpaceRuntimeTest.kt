package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.DEFAULT_IDLE_SHUTDOWN_MINUTES
import com.jupydroid.app.domain.model.DERIVED_VARIABLE_NAMES
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Every Space process runs under proot with the Space as `/` (ADR-0073), so the command line is
 * proot's and every path the process is handed is named inside the root.
 */
class SpaceRuntimeTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val nativeDir = File("/data/app/abc==/lib/arm64")
  private val baseDir = File("/data/data/com.jupydroid.app/files/spaces/base")
  private val runtime = SpaceRuntime(spaceDir = baseDir, nativeLibraryDir = nativeDir)

  private val spaceDir = File("/data/data/com.jupydroid.app/files/spaces/space-1")
  private val userSpaceRuntime = SpaceRuntime(spaceDir = spaceDir, nativeLibraryDir = nativeDir)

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
   * Every Space process, not just the one being debugged. Android refuses some syscalls
   * with SECCOMP_RET_TRAP, and an unhandled SIGSYS terminates the process - which is the
   * only reason `import numpy` used to be fatal. The handler turns the
   * refusal back into the ENOSYS the kernel already returned. Setting it here rather than
   * per-launcher is what makes the server, the kernel and every future subprocess behave
   * the same; a Space where only some processes survive a refusal is the worst outcome.
   */
  @Test
  fun environment_preloadsTheSigsysHandlerByItsPathInsideTheRoot() {
    val preload = SpaceRuntime(spaceWithHandler(), nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so", preload)
  }

  /**
   * The reports must go to a file, not stderr: ipykernel captures a kernel's stderr and
   * forwards it as cell output, so reporting there prints "SIGSYS seccomp-refused" into the
   * user's notebook on every numpy import. Measured on device before this was set.
   */
  @Test
  fun environment_sendsSigsysReportsToALogFileRatherThanTheUsersCellOutput() {
    val env = SpaceRuntime(spaceWithHandler(), nativeDir).environment()

    assertEquals("/tmp/sigsys.log", env["JUPYDROID_SIGSYS_LOG"])
  }

  /** A Space extracted before the handler existed must not get a preload pointing at nothing. */
  @Test
  fun environment_omitsThePreloadWhenTheHandlerIsNotInTheRootfs() {
    val empty = tempFolder.newFolder("space-without-handler")

    assertFalse(SpaceRuntime(empty, nativeDir).environment().containsKey("LD_PRELOAD"))
  }

  /**
   * **The x86_64 interposer joins the preload when the rootfs carries it**, and the arm64 rootfs
   * does not carry it - musl already issues the `*at` syscalls there, so it would be dead code
   * (`tools/rootfs/musl_at_shim.c`). One list rather than a per-ABI branch in Kotlin: the rootfs
   * that needs the shim is the rootfs that ships it.
   */
  @Test
  fun environment_preloadsTheAtShimBesideTheReporterWhenTheRootfsHasBoth() {
    val installed = spaceWithHandler().apply { File(this, "lib/libmusl_at_shim.so").writeText("ELF") }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so /lib/libmusl_at_shim.so", preload)
  }

  /** And a rootfs with the shim but no reporter still gets the shim: they are independent. */
  @Test
  fun environment_preloadsTheAtShimOnItsOwn() {
    val installed = spaceWith("lib/libmusl_at_shim.so")

    assertEquals("/lib/libmusl_at_shim.so", SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD"))
  }

  /**
   * The proc-fd interposer joins the preload when the rootfs carries it, ahead of the at-shim:
   * both define access(), and preload order decides which definition callers resolve -
   * proc_fd's is the one that also answers /proc/self/fd (`tools/rootfs/proc_fd_shim.c`).
   */
  @Test
  fun environment_preloadsTheProcFdShimAheadOfTheAtShim() {
    val installed = spaceWith("lib/libproc_fd_shim.so").apply {
      File(this, "lib/libmusl_at_shim.so").writeText("ELF")
    }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libproc_fd_shim.so /lib/libmusl_at_shim.so", preload)
  }

  /**
   * The shm-sem interposer joins the preload where the image carries it: it is what
   * `sem_open`'s publish reaches for under Android's link() denial
   * (`tools/rootfs/shm_sem_shim.c`).
   */
  @Test
  fun environment_preloadsTheShmSemShimWhereTheImageCarriesIt() {
    val installed = spaceWith("lib/libshm_sem_shim.so")

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libshm_sem_shim.so", preload)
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
      jupyterServerArgs("/home/jupydroid", "t", DEFAULT_IDLE_SHUTDOWN_MINUTES, debuggable = true).any {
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
   * musl's own resolver cannot be redirected: this
   * joins the other two preloads exactly like they join each other, filtered by presence alone.
   */
  @Test
  fun environment_preloadsTheGetaddrinfoShimBesideTheOthersWhenTheRootfsHasIt() {
    val installed = spaceWithHandler().apply { File(this, "lib/libgetaddrinfo_shim.so").writeText("ELF") }

    val preload = SpaceRuntime(installed, nativeDir).environment().getValue("LD_PRELOAD")

    assertEquals("/lib/libsigsys_report.so /lib/libgetaddrinfo_shim.so", preload)
  }

  /**
   * The `jupydroid-proot` shim names its socket `jupydroid-proot-<id>` from this variable,
   * and the id is the Space directory's own name: [spaceDirIn] files a Space under `spaces/<id>`.
   */
  @Test
  fun environment_namesTheSpaceSoItsProotShimFindsItsService() {
    assertEquals("space-1", userSpaceRuntime.environment()["JUPYDROID_SPACE_ID"])
  }

  /** Sourced from Android's ConnectivityManager, bypassing /etc/resolv.conf entirely. */
  @Test
  fun environment_namesTheConfiguredNameserversWhenTheShimIsPresent() {
    val installed = spaceWith("lib/libgetaddrinfo_shim.so")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8", "1.1.1.1") })

    assertEquals("8.8.8.8,1.1.1.1", runtime.environment()["JUPYDROID_NAMESERVERS"])
  }

  /** No servers to report yet (e.g. no network observed since launch) - omitted, not blank. */
  @Test
  fun environment_omitsNameserversWhenNoneAreReported() {
    val installed = spaceWith("lib/libgetaddrinfo_shim.so")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { emptyList() })

    assertFalse(runtime.environment().containsKey("JUPYDROID_NAMESERVERS"))
  }

  /** A Space extracted before the shim existed must not get nameservers a shim cannot use. */
  @Test
  fun environment_omitsNameserversWhenTheShimIsNotInTheRootfs() {
    val installed = tempFolder.newFolder("space-without-getaddrinfo-shim")
    val runtime = SpaceRuntime(installed, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8") })

    assertFalse(runtime.environment().containsKey("JUPYDROID_NAMESERVERS"))
  }

  /**
   * glibc's resolver reads `etc/resolv.conf` where musl's cannot be redirected to it - the file
   * is rewritten on every server start so a network change reaches the next kernel, the same
   * freshness the nameserver snapshot gives musl's (ADR-0166).
   */
  @Test
  fun writeGnuResolvConf_namesTheConfiguredNameservers() {
    val spaceDir = tempFolder.newFolder("space")
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8", "1.1.1.1") })

    runtime.writeGnuResolvConf()

    assertEquals("nameserver 8.8.8.8\nnameserver 1.1.1.1\n", File(spaceDir, "etc/resolv.conf").readText())
  }

  /** No servers to report yet - there is nothing truer to write, so the file is left as it is. */
  @Test
  fun writeGnuResolvConf_leavesTheFileWhenNoServersAreReported() {
    val spaceDir = tempFolder.newFolder("space")
    val resolvConf = File(spaceDir, "etc/resolv.conf").apply {
      parentFile?.mkdirs()
      writeText("nameserver 192.0.2.1\n")
    }
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { emptyList() })

    runtime.writeGnuResolvConf()

    assertEquals("nameserver 192.0.2.1\n", resolvConf.readText())
  }

  /** The image's entry may be a symlink; following it would write outside the Space's own file. */
  @Test
  fun writeGnuResolvConf_replacesASymlinkRatherThanFollowingIt() {
    val spaceDir = tempFolder.newFolder("space")
    val outside = tempFolder.newFile("outside.conf").apply { writeText("nameserver 192.0.2.9\n") }
    val resolvConf = File(spaceDir, "etc/resolv.conf")
    resolvConf.parentFile?.mkdirs()
    java.nio.file.Files.createSymbolicLink(resolvConf.toPath(), outside.toPath())
    val runtime = SpaceRuntime(spaceDir, nativeDir, dnsServers = DnsServerSource { listOf("8.8.8.8") })

    runtime.writeGnuResolvConf()

    assertFalse(java.nio.file.Files.isSymbolicLink(resolvConf.toPath()))
    assertEquals("nameserver 8.8.8.8\n", resolvConf.readText())
    assertEquals("nameserver 192.0.2.9\n", outside.readText())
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

  private fun rootOf(command: List<String>): String = command[command.indexOf("-r") + 1]

  private fun spaceWithHandler(): File = spaceWith("lib/libsigsys_report.so")

  /** A Space whose `usr/share` carries a kernelspec [name] running [interpreter]. */
  private fun spaceWithKernel(name: String, interpreter: String): File {
    val space = spaceWith("lib/libsigsys_report.so")
    val kernels = File(space, "usr/share/jupyter/kernels/$name")
    kernels.mkdirs()
    val spec = File(kernels, "kernel.json")
    spec.writeText("{\"argv\":[\"$interpreter\",\"-m\",\"jupydroid_kernel\"]}")
    return space
  }

  private fun spaceWith(library: String): File = tempFolder.newFolder().apply {
    File(this, library).apply { parentFile!!.mkdirs() }.writeText("ELF")
  }
}
