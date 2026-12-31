package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.kernelDirsOf
import com.jupydroid.app.domain.model.DEFAULT_KERNEL_ID
import com.jupydroid.app.domain.model.DEFAULT_TERMINAL_SHELL
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TerminalShell
import com.jupydroid.app.domain.model.effectiveDefaultKernel
import com.jupydroid.app.domain.model.effectiveTerminalShell
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * The command line and environment for running a process in a Space.
 *
 * **A Space is its own system** (ADR-0073): [spaceDir] holds the whole image plus what the Space
 * writes - its `home`, `tmp`, `pkgs` and `run` - and every process runs under proot with
 * [spaceDir] as `/`. So the image runs as it was built: `/usr/bin/python3` is simply itself, and
 * every path a process is handed is named inside the root ([SpaceDirs.inRoot]). A host path would
 * be translated into the root, where it does not exist.
 *
 * proot is the one thing exec'd from [nativeLibraryDir], the only directory whose SELinux context
 * permits `execve` at targetSdk 36 ([ProotCommand]).
 *
 * ```
 * SpaceRuntime(spaceDir, File(applicationInfo.nativeLibraryDir)).command("-m", "jupyter_server")
 * ```
 */
class SpaceRuntime(
  private val spaceDir: File,
  nativeLibraryDir: File,
  private val dnsServers: DnsServerSource = DnsServerSource { emptyList() },
  /** The Space's own variables from its settings, laid under [environment] in every process. */
  private val variables: Map<String, String> = emptyMap(),
  /** The id the Space's settings stored, resolved on this Space's disk once - see [terminalShell]. */
  terminalShell: String = DEFAULT_TERMINAL_SHELL,
  /** The kernelspec the Space's settings stored, resolved on its disk once - see [defaultKernel]. */
  defaultKernel: String = DEFAULT_KERNEL_ID,
) {
  /**
   * The shell this Space's next processes run: the stored pick resolved against this `spaceDir`
   * once, at construction - a start's one answer - so `SHELL` and the server's `shell_command`
   * name the same in-root path and a pick `apk del` removed falls back to `sh` rather than exec
   * a binary that is not there ([effectiveTerminalShell]).
   */
  val terminalShell: TerminalShell = resolveTerminalShell(spaceDir, terminalShell)

  /**
   * The kernel this Space's notebooks start, resolved against the Space's disk once, as [terminalShell]
   * is: the stored name while a spec of it is there, else `python3` ([effectiveDefaultKernel]), which
   * the server's `default_kernel_name` and [environment]'s `JUPYDROID_DEFAULT_KERNEL` then agree on.
   */
  private val defaultKernel: String = resolveDefaultKernel(spaceDir, defaultKernel)

  /** The writable half's layout, from the one home [SpaceDirs.ensure] provisions too. */
  private val dirs = SpaceDirs(spaceDir)

  /** Every process starts in the workspace, which a terminal inherits when it is given no cwd. */
  private val proot = ProotCommand(
    nativeLibraryDir = nativeLibraryDir,
    root = spaceDir,
    inRootWorkingDir = dirs.inRoot(dirs.workspace),
    sharedGnu = SpaceGnuStore.beside(spaceDir),
  )

  /**
   * The terminal's PATH: pkgs/bin first, so a user's console script shadows the shipped one - the
   * precedence ~/.local/bin takes over /usr/bin on a desktop. gnu-bin trails it: the bridge's
   * wrappers (SpaceDirs.gnuBin) answer for pkgs-gnu/bin's scripts under the glibc kernel env, and a
   * musl-side install of the same name still shadows. The rest is the image's own login PATH
   * (etc/profile in the shipped rootfs) - a Space's shell is never login, so this is the only PATH
   * a terminal sees, and /sbin/apk must resolve through it.
   */
  private val spacePath: String = listOf(
    dirs.inRoot(File(dirs.pkgs, "bin")),
    dirs.inRoot(dirs.gnuBin),
    "/usr/local/sbin",
    "/usr/local/bin",
    "/usr/sbin",
    "/usr/bin",
    "/sbin",
    "/bin",
  ).joinToString(":")

  /** The Space's interpreter run with [args], under proot. */
  fun command(vararg args: String): List<String> = proot.argv(listOf(SPACE_INTERPRETER) + args)

  /** What a process in the Space sees, every path named inside its root. */
  fun environment(): Map<String, String> = mapOf(
    // No Space process is an Android process, so none of them get a tombstone from
    // debuggerd. Without this a fatal signal leaves nothing at all to debug.
    "PYTHONFAULTHANDLER" to "1",
    "HOME" to dirs.inRoot(dirs.workspace),
    "TMPDIR" to dirs.inRoot(dirs.tmp),
    // jupyter_server writes `jpserver-*.json` and kernel connection files here, and the
    // app reads the same dir back through `JupyterRuntimeFile` to learn the bound port.
    // On every Space process, not only the server, so `jupyter --runtime-dir`, kernels
    // and terminals agree with the app about which Space a runtime file belongs to.
    "JUPYTER_RUNTIME_DIR" to dirs.inRoot(dirs.runtime),
    // The kernelspec the server starts a session with, so a terminal's `jupydroid-env pip` installs
    // for the interpreter the notebooks run (`app/src/main/assets/space-tools/jupydroid-env.sh`).
    // The launcher hands the same name to `jupyter_server` as a CLI argument, which no child reads.
    "JUPYDROID_DEFAULT_KERNEL" to defaultKernel,
    // One setting decides the shell for all three things that go looking for one, and it is
    // load-bearing for the third rather than merely tidy:
    //   - jupyter_server_terminals consults it before falling back to `which("sh")`
    //     (`JupyterServerLauncher` pins `shell_command` outright, so this is its belt);
    //   - pexpect resolves it for a cell's printing escape, `!ls`, which would otherwise search PATH;
    //   - and `IPython/utils/_process_common.py:86-90` passes it as `Popen(executable=...)` for the
    //     *capture* escape, `files = !ls`.
    // The resolved pick, the same value the server's `shell_command` is given.
    "SHELL" to terminalShell.path,
    // An interactive `sh` reads `ENV` for exactly its own startup - a login `~/.profile` is never
    // one here - and that file follows `cd` into a project's environment. zsh's half is the drop-in
    // `/etc/zsh/zshrc.d/` this names, which Alpine's own zshrc sources; no shell's rc is edited.
    "ENV" to "/${JupydroidProjectEnv.HOOK_PATH}",
    "PATH" to spacePath,
    "JUPYDROID_DEFAULT_KERNEL_IS_GNU" to
      when (defaultKernelInterpreterIsGnu(spaceDir, defaultKernel)) {
        true -> "1"
        false -> "0"
      },
  ) + pipInstallBase(dirs.inRoot(dirs.pkgs)) + spaceIdentity() + prootDistroProot() + sigsysHandler() +
    dnsResolverShim() + browserEnvironment(spaceDir)

  /**
   * The `jupydroid-proot` shim names its launch socket `jupydroid-proot-<id>` from this
   * variable; the directory's own name is the id, since `spaceDirIn` files a Space under
   * `spaces/<id>` (`app/src/main/java/com/jupydroid/app/data/space/SpacesDirectory.kt`).
   */
  private fun spaceIdentity(): Map<String, String> = mapOf("JUPYDROID_SPACE_ID" to spaceDir.name)

  /**
   * proot-distro resolves proot through PD_PROOT_BIN, not PATH: without the override a
   * `pd`/`proot-distro` call (the escape hatch beside `docker`, which sets it itself) would
   * search PATH for a `proot` that is deliberately absent - the app's shim is the only
   * proot a Space may spawn, because it reaches the sibling-launch service instead of
   * nesting (proot-distro@f8abdd9 proot_distro/cli.py).
   */
  private fun prootDistroProot(): Map<String, String> = mapOf("PD_PROOT_BIN" to "/usr/local/bin/jupydroid-proot")

  /**
   * Android refuses syscalls outside bionic's allowlist with SECCOMP_RET_TRAP, and an
   * unhandled SIGSYS terminates the process - the whole reason `import numpy` used to die.
   * The handler reports the syscall and
   * returns, leaving in place the ENOSYS the kernel already set.
   *
   * Omitted rather than dangling when absent, so a Space extracted by an older version
   * gets a clean environment instead of a preload pointing at nothing. Presence is checked on the
   * host; the preload is named inside the root, where the process's loader looks for it.
   *
   * **[AT_SHIM] rides the same variable, and only the rootfs that needs it carries it.** On
   * x86_64 musl issues four legacy syscalls Android refuses - `lstat`, `access`, `mkdir`,
   * `unlink` - where bionic issues the `*at` forms; on arm64 those four are not in the kernel ABI
   * at all, so musl already issues `*at` and the shim would be dead code. Which ABI gets it is
   * therefore decided in `tools/rootfs/Dockerfile`, not here: the rootfs that needs the shim is
   * the rootfs that ships it, and this just preloads what it finds.
   *
   * The reports go to a log file, never stderr: ipykernel captures a kernel's stderr and
   * forwards it as cell output, so reporting there would print "SIGSYS seccomp-refused" into
   * the user's notebook on every numpy import. Measured on device, not guessed.
   */
  private fun sigsysHandler(): Map<String, String> {
    val logPath = "${dirs.inRoot(dirs.tmp)}/$SIGSYS_LOG"
    val sigsysLog = mapOf("JUPYDROID_SIGSYS_LOG" to logPath).takeIf { inImage(SIGSYS_HANDLER) }
    val preloads = PRELOADS.filter(::inImage)
    if (preloads.isEmpty()) return emptyMap()
    // Space-separated, which is what the musl loader splits `LD_PRELOAD` on - the same as glibc.
    return mapOf("LD_PRELOAD" to preloads.joinToString(" ") { "/$it" }) + sigsysLog.orEmpty()
  }

  /**
   * musl's own resolver cannot be redirected to a writable resolv.conf - it reads the real
   * path through a raw inlined syscall no LD_PRELOAD can intercept
   * - so [DnsServerSource]'s addresses go straight to
   * `tools/rootfs/getaddrinfo_shim.c` as an environment variable instead of a file.
   *
   * Omitted, not blank, when there is nothing to report yet (e.g. no network observed since
   * launch): a shim with no configured nameservers falls through to musl's own (broken) lookup,
   * exactly as if this preload were absent, rather than querying an empty list forever.
   */
  private fun dnsResolverShim(): Map<String, String> {
    if (!inImage(GETADDRINFO_SHIM)) return emptyMap()
    val servers = dnsServers.current()
    val nameservers = mapOf("JUPYDROID_NAMESERVERS" to servers.joinToString(",")).takeIf { servers.isNotEmpty() }
    return nameservers.orEmpty()
  }

  /**
   * Writes `etc/resolv.conf` with [DnsServerSource]'s current nameservers, for the gnu kernel:
   * glibc's resolver reads that file where musl's cannot be redirected to it
   * ([dnsResolverShim] is the musl answer). Called on every server start so a network change
   * reaches the next kernel - the same freshness the nameserver snapshot in [environment] gives
   * musl's.
   *
   * The file is deleted before it is written: the image's entry may be a symlink, and following
   * it would write wherever it points instead of the Space's own file. An empty answer writes
   * nothing - there is no truer configuration to invent.
   */
  fun writeGnuResolvConf() {
    val servers = dnsServers.current()
    if (servers.isEmpty()) return
    val resolvConf = File(spaceDir, "etc/resolv.conf")
    resolvConf.parentFile?.mkdirs()
    resolvConf.delete()
    resolvConf.writeText(servers.joinToString("\n", postfix = "\n") { "nameserver $it" })
  }

  /**
   * A [ProcessBuilder] running the Space's interpreter with [args], with Android's own
   * environment replaced by the Space's. Shared so the short-lived [PythonRunner] and the
   * long-lived server launcher cannot drift apart on how a Space process is set up.
   */
  fun processBuilder(args: List<String>, extraEnv: Map<String, String> = emptyMap()): ProcessBuilder =
    spaceProcess(command(*args.toTypedArray()), extraEnv)

  /**
   * A [ProcessBuilder] that execs [args] as given - with **no interpreter prefix** - under proot
   * and the Space environment. Console scripts such as [SPACE_PYLSP] must run this way: proot
   * execs one through its `#!` line as the kernel would, while pushing it through [command] would
   * make it `python3 <path>`. [killOnExit] is proot's own ([ProotCommand.argv]).
   */
  fun execProcessBuilder(
    args: List<String>,
    extraEnv: Map<String, String> = emptyMap(),
    killOnExit: Boolean = false,
  ): ProcessBuilder = spaceProcess(proot.argv(args, killOnExit), extraEnv)

  private fun spaceProcess(argv: List<String>, extraEnv: Map<String, String>): ProcessBuilder =
    ProcessBuilder(argv).apply {
      // Android's PATH and linker variables would otherwise leak into the Space. The Space's own
      // variables go first, so a derived name always wins: the port refuses one, and this keeps a
      // Space whose disk and processes agree even if one got past it (ADR-0072).
      environment().clear()
      environment().putAll(variables + proot.environment() + this@SpaceRuntime.environment() + extraEnv)
    }

  private fun inImage(relative: String): Boolean = File(spaceDir, relative).isFile

  private companion object {
    /** Built by tools/rootfs/Dockerfile; see tools/rootfs/sigsys_report.c. */
    const val SIGSYS_HANDLER = "lib/libsigsys_report.so"

    /** Built into both ABIs; see tools/rootfs/proc_fd_shim.c for the apk publish path it reroutes. */
    const val PROC_FD_SHIM = "lib/libproc_fd_shim.so"

    /** Built into the x86_64 image alone; see tools/rootfs/musl_at_shim.c. */
    const val AT_SHIM = "lib/libmusl_at_shim.so"

    /** Built into both ABIs - the bug it answers is real on the tablet too; see getaddrinfo_shim.c. */
    const val GETADDRINFO_SHIM = "lib/libgetaddrinfo_shim.so"

    /**
     * Built into both ABIs like proc_fd: the link() denial it answers for musl's `sem_open`
     * publish is platform policy, not an arch difference; see tools/rootfs/shm_sem_shim.c.
     */
    const val SHM_SEM_SHIM = "lib/libshm_sem_shim.so"

    /**
     * In load order: the reporter first, so it is armed before the shims' own calls run, and
     * proc_fd before at_shim so its access() - the one that also answers /proc/self/fd - is the
     * definition every caller resolves on x86_64 too. The shm-sem shim is last: it defines only
     * sem_open()/sem_close(), which no other entry here does.
     */
    val PRELOADS = listOf(SIGSYS_HANDLER, PROC_FD_SHIM, AT_SHIM, GETADDRINFO_SHIM, SHM_SEM_SHIM)

    /** In the Space's own tmp/, which [SpaceDirs.ensure] provisions before any process runs. */
    const val SIGSYS_LOG = "sigsys.log"
  }
}

/**
 * [stored] resolved on [spaceDir]'s disk: the catalog entry whose file is there, else `sh`.
 * The file is named in the root ([TerminalShell.path]); the host-side check reads it under
 * [spaceDir].
 */
private fun resolveTerminalShell(spaceDir: File, stored: String): TerminalShell {
  val candidate = TERMINAL_SHELL_CATALOG.firstOrNull { it.id == stored }
  val exists = candidate != null && File(spaceDir, candidate.path.removePrefix("/")).isFile
  return effectiveTerminalShell(stored, exists)
}

/**
 * What grounds a pip in the Space, on every process that inherits it - [pkgsInRoot] as the Space's
 * processes name it. PEP 668: Alpine marks the interpreter EXTERNALLY-MANAGED, so bare
 * `pip install` is refused - and even `--user` is refused without `--break-system-packages`
 * (measured on-device). The managed answer is the Space's own user base: `PYTHONUSERBASE` puts
 * `pkgs/lib/...` on sys.path for kernel, terminal, `%pip` and LSP alike. `--user` itself is base's
 * `usr/pip.conf` ([SpacePipConfig]), not `PIP_USER` here, because a venv's pip would inherit it and
 * refuse every install.
 */
private fun pipInstallBase(pkgsInRoot: String): Map<String, String> = mapOf(
  "PYTHONUSERBASE" to pkgsInRoot,
  "PIP_ONLY_BINARY" to ":all:",
  "PIP_BREAK_SYSTEM_PACKAGES" to "1",
)

/**
 * Python's `webbrowser` is given the Colab CLI's helper only in a Space whose install script wrote
 * it: a Space that never installed the tool carries no `BROWSER` override, and the helper states
 * the host browser is outside the Space instead of silently doing nothing
 * (`app/src/main/assets/install-scripts/google-colab-cli.sh`).
 */
private fun browserEnvironment(spaceDir: File): Map<String, String> {
  val helper = "usr/local/bin/jupydroid-open-url"
  if (!File(spaceDir, helper).isFile) return emptyMap()
  return mapOf("BROWSER" to "/$helper")
}

/**
 * [stored] resolved on [spaceDir]'s catalogue: the kernel name when a spec of it is on disk, else
 * `python3`. [kernelDirsOf] is the search path a stopped Space's picker reads
 * (`DiskKernelSpecs`), so the name this exports and the name the picker shows cannot disagree.
 */
private fun resolveDefaultKernel(spaceDir: File, stored: String): String =
  effectiveDefaultKernel(stored, kernelDirsOf(SpaceDirs(spaceDir)).map { (name, _) -> name })

/**
 * Whether the default kernelspec starts the gnu payload's interpreter - `argv[0]` under
 * `/opt/gnu/` - rather than the image's musl `python3`. A spec that is missing or malformed
 * answers false: with no proven gnu kernel there is nothing for bare pip to be told apart from.
 */
private fun defaultKernelInterpreterIsGnu(spaceDir: File, kernelName: String): Boolean {
  val specEntry = kernelDirsOf(SpaceDirs(spaceDir)).firstOrNull { it.first == kernelName }
  val interpreter = specEntry?.let { entry ->
    runCatching {
      val specText = File(entry.second, "kernel.json").readText()
      val spec = Json.parseToJsonElement(specText)
      val specObject = spec.jsonObject
      val argvValue = specObject["argv"] ?: error("no argv in '${entry.second}/kernel.json'")
      val argv = argvValue.jsonArray
      val first = argv[0]
      val node = first.jsonPrimitive
      node.content
    }.getOrNull()
  }
  return interpreter?.startsWith("/opt/gnu/") == true
}
