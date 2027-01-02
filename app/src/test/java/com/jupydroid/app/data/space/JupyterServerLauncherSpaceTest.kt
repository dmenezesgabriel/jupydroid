package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.spaceProcessVariables
import kotlinx.coroutines.runBlocking
import mockwebserver3.junit4.MockWebServerRule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.ServerSocket
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * **`start(space)` launches the Space it is handed**, not a Space baked in at construction: the
 * server's runtime dir, root, cwd and log all come from that Space's own directory, provisioned on
 * the spot from a directory holding nothing but `config.json`.
 *
 * Real processes, real files: [FakeProotScript] stands in for proot and [FakeJupyterServerScript]
 * for the Space's interpreter, so what is asserted is what the launcher did to the filesystem and
 * the process, not what it meant to do.
 * `runBlocking`, not `runTest`: the launcher polls with `delay`, which virtual time would skip
 * straight past a script that has not written its file yet.
 */
class JupyterServerLauncherSpaceTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @get:Rule val serverRule = MockWebServerRule()

  /** The port the fake server reports, held by a real HTTP server that answers `api/status`: a start
   * is complete only when the server it names is serving, so a fake that names a silent port could
   * not stand in for a started one.
   */
  private val servingPort: Int
    get() {
      val server = serverRule.server
      server.dispatcher = AnsweringMockServer()
      return server.port
    }

  private val spacesDir by lazy { tempFolder.newFolder("spaces") }
  private val baseDir by lazy { spaceDirIn(spacesDir, "base").apply { mkdirs() } }
  private val nativeDir by lazy { FakeProotScript.installIn(tempFolder.newFolder("native")) }
  private val spaceOne = Space(id = "space-1", name = "One", kernels = emptyList())

  /** What the launcher's `settingsFor` answers right now - a test changes it between starts. */
  private var spaceOneSettings = SpaceSettings()

  /** What the launcher's `defaultKernelFor` answers right now - a test changes it between starts. */
  private var spaceOneDefaultKernel = "python3"

  /** What the launcher's `mcpPortFor` answers right now - a test changes it between starts. */
  private var spaceOneMcpPort = 41234

  /**
   * Killed by pid rather than through `stop()`: nothing answers `api/shutdown` at the port these
   * fakes report, so `stop()` would wait out its whole timeout. `JupyterServerLauncherStopTest`
   * is what tests `stop()`.
   */
  @After
  fun killTheServer() {
    killSpaceOnesServer()
  }

  /**
   * A setting is read **at each start**, never at construction: a launcher lives for the process,
   * and a Space configured on the home after its first run must start differently next time. Both
   * of a Space's start paths - the home's Run and a cell's restart after an idle stop - go through
   * `start`, so this is the one place both are held to it.
   */
  @Test
  fun eachStartReadsTheSpacesIdleShutdownAsItIsThen() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    spaceOneSettings = SpaceSettings(idleShutdownMinutes = 2)
    launcher.start(spaceOne)
    val first = serverArgs()
    killSpaceOnesServer()

    spaceOneSettings = SpaceSettings(idleShutdownMinutes = 0)
    launcher.start(spaceOne)

    assertTrue(first.toString(), "--ServerApp.shutdown_no_activity_timeout=120" in first)
    assertTrue(serverArgs().toString(), "--ServerApp.shutdown_no_activity_timeout=0" in serverArgs())
  }

  /** The default is read at each start, as the settings are: Settings may pick another while stopped. */
  @Test
  fun eachStartGivesTheServerTheSpacesDefaultKernelAsItIsThen() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    launcher.start(spaceOne)
    val first = serverArgs()
    killSpaceOnesServer()

    spaceOneDefaultKernel = "stats"
    launcher.start(spaceOne)

    assertTrue(first.toString(), "--MappingKernelManager.default_kernel_name=python3" in first)
    assertTrue(serverArgs().toString(), "--MappingKernelManager.default_kernel_name=stats" in serverArgs())
  }

  /**
   * A port is picked at each start, never once per launcher: two Spaces run at once, and a port
   * fixed for both fails the second one's bind.
   */
  @Test
  fun eachStartGivesTheMcpServerThePortPickedThen() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    launcher.start(spaceOne)
    val first = serverArgs()
    killSpaceOnesServer()

    spaceOneMcpPort = 41235
    launcher.start(spaceOne)

    assertTrue(first.toString(), "--MCPExtensionApp.mcp_port=41234" in first)
    assertTrue(serverArgs().toString(), "--MCPExtensionApp.mcp_port=41235" in serverArgs())
  }

  /**
   * The Space's own variables reach the server as they are stored at that start - and through it
   * every kernel and terminal, which `jupyter_client` and terminado start from a copy of the
   * server's `os.environ`.
   */
  @Test
  fun eachStartGivesTheServerTheSpacesVariablesAsTheyAreThen() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    spaceOneSettings = SpaceSettings(environmentVariables = mapOf("GREETING" to "hello"))
    launcher.start(spaceOne)
    val first = serverEnv()
    killSpaceOnesServer()

    spaceOneSettings = SpaceSettings(environmentVariables = mapOf("GREETING" to "bye"))
    launcher.start(spaceOne)

    assertTrue(first.toString(), "GREETING=hello" in first)
    assertTrue(serverEnv().toString(), "GREETING=bye" in serverEnv())
  }

  /**
   * The cap reaches the server as both names OpenBLAS reads, and no cap as neither - beside the
   * derived set rather than clobbered by it.
   */
  @Test
  fun aThreadCapGivesTheServerBothNamesAndNoCapGivesNeither() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    spaceOneSettings = SpaceSettings(threadCap = 1)
    launcher.start(spaceOne)
    val capped = serverEnv()
    killSpaceOnesServer()

    spaceOneSettings = SpaceSettings()
    launcher.start(spaceOne)

    assertTrue(capped.toString(), "OPENBLAS_NUM_THREADS=1" in capped && "OMP_NUM_THREADS=1" in capped)
    assertTrue(serverEnv().toString(), serverEnv().none { it.startsWith("OPENBLAS_NUM_THREADS=") })
    assertTrue(serverEnv().toString(), serverEnv().none { it.startsWith("OMP_NUM_THREADS=") })
  }

  /**
   * The stored shell pick is resolved on the Space's disk **at each start**: a `bin/zsh` it has
   * lands as `SHELL` and `shell_command`, and one `apk del` removed since falls back to `sh` -
   * the same rule [effectiveTerminalShell] gives the Settings field, so they cannot disagree.
   */
  @Test
  fun eachStartResolvesTheSpacesTerminalShellOnTheDiskAsItIsThen() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    File(spaceOneDir(), "bin/zsh").apply { parentFile!!.mkdirs() }.writeText("fake")
    spaceOneSettings = SpaceSettings(terminalShell = "zsh")
    launcher.start(spaceOne)
    val pickedEnv = serverEnv()
    val pickedArgs = serverArgs()
    killSpaceOnesServer()

    File(spaceOneDir(), "bin/zsh").delete()
    launcher.start(spaceOne)

    assertTrue(pickedEnv.toString(), "SHELL=/bin/zsh" in pickedEnv)
    assertTrue(pickedArgs.toString(), pickedArgs.any { """"shell_command": ["/bin/zsh"]""" in it })
    assertTrue(serverEnv().toString(), "SHELL=/bin/sh" in serverEnv())
    assertTrue(serverArgs().toString(), serverArgs().any { """"shell_command": ["/bin/sh"]""" in it })
  }

  /**
   * The script runs **before** the server - no runtime file exists yet - from the workspace, with
   * the Space's own variables, which is what lets it prepare what the server and kernels then find.
   */
  @Test
  fun aStartupScriptRunsBeforeTheServerInTheWorkspaceWithTheSpacesVariables() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    spaceOneSettings = SpaceSettings(
      environmentVariables = mapOf("GREETING" to "hello"),
      startupScript = """echo "${'$'}GREETING" > startup.txt
        |[ -e "${'$'}FAKE_PROOT_ROOT${'$'}JUPYTER_RUNTIME_DIR/jpserver-1.json" ] && echo late >> startup.txt
        |exit 0
      """.trimMargin(),
    )

    launcher.start(spaceOne)

    assertEquals("hello", File(spaceOneDir(), "home/jupydroid/startup.txt").readText().trim())
  }

  /** A failed script fails the start in words the home shows: its status and what it printed last. */
  @Test
  fun aFailingStartupScriptFailsTheStartWithItsStatusAndOutputAndStartsNoServer() {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    spaceOneSettings = SpaceSettings(startupScript = "echo nope\nexit 3")

    val error = assertThrows(IllegalStateException::class.java) { runBlocking { launcher.start(spaceOne) } }

    assertTrue(error.message!!, "status 3" in error.message!! && "nope" in error.message!!)
    assertFalse("no server may start after a failed script", File(spaceOneDir(), "run/pid").exists())
  }

  @Test
  fun aBlankStartupScriptRunsNothing() = runBlocking {
    launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }.start(spaceOne)

    assertFalse(File(spaceOneDir(), "run/startup.log").exists())
  }

  private fun serverArgs(): List<String> = File(spaceOneDir(), "run/args").readLines()

  private fun serverEnv(): List<String> = File(spaceOneDir(), "run/env").readLines()

  private fun killSpaceOnesServer() {
    File(spaceOneDir(), "run/pid").takeIf { it.isFile }?.readText()?.trim()?.toLong()
      ?.let { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
  }

  /** A killed server removes nothing, so a start begins from an empty `run/` (ADR-0128). */
  @Test
  fun start_clearsWhatAKilledServerLeftInRun() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    val stale = listOf("jpserver-9-open.html", "jpserver-mcp-9.json", "kernel-abc.json")
      .map { staleRunEntry(it) }

    launcher.start(spaceOne)

    assertEquals(emptyList<File>(), stale.filter(File::exists))
  }

  /** One file the previous run left in `run/`, the way a killed server leaves it. */
  private fun staleRunEntry(name: String): File {
    val file = File(spaceOneDir(), "run/$name")
    file.parentFile!!.mkdirs()
    file.writeText("stale")
    return file
  }

  /**
   * `tmp/` is the Space's `TMPDIR`, so a killed run leaves proot's own temp directories and the
   * kernel's `ipykernel_*` scratch there where it leaves runtime files in `run/`. A start begins
   * from an empty one, and what the workspace holds is untouched.
   */
  @Test
  fun start_clearsWhatAKilledRunLeftInScratch() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    val stale = staleScratch()
    val kept = File(spaceOneDir(), "home/jupydroid/kept.txt").apply {
      parentFile!!.mkdirs()
      writeText("kept")
    }

    launcher.start(spaceOne)

    assertEquals(emptyList<File>(), stale.filter(File::exists))
    assertTrue("expected the workspace's own file to survive", kept.isFile)
    assertEquals("a start leaves only what that run wrote", emptyList<File>(), scratchEntries())
  }

  /** What a dead run left in space-1's `tmp/`: proot's directory, a kernel's, and the SIGSYS log. */
  private fun staleScratch(): List<File> =
    listOf("proot-9-abCDef/conn.json", "ipykernel_42/conn.json", "sigsys.log").map(::staleScratchEntry)

  private fun staleScratchEntry(name: String): File = File(spaceOneDir(), "tmp/$name").apply {
    parentFile!!.mkdirs()
    writeText("stale")
  }

  /** Every entry in space-1's `tmp/`, as the start left it. */
  private fun scratchEntries(): List<File> = File(spaceOneDir(), "tmp").listFiles()!!.toList()

  /**
   * The run before this one leaves its log in the Space's `server-logs/`, so the restart after a
   * crash does not overwrite the crash's account of itself (ADR-0167); `run/` still holds only
   * this run's files.
   */
  @Test
  fun start_archivesThePreviousRunsServerLog() = runBlocking {
    val launcher = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }
    File(spaceOneDir(), "run").mkdirs()
    File(spaceOneDir(), "run/jupyter_server.log").writeText("the run that crashed\n")

    launcher.start(spaceOne)

    val archives = File(spaceOneDir(), "server-logs").listFiles().orEmpty().toList()
    assertEquals(1, archives.size)
    assertTrue(archives[0].name, archives[0].name.startsWith("jupyter_server-"))
    assertEquals("the run that crashed\n", archives[0].readText())
    val live = File(spaceOneDir(), "run/jupyter_server.log")
    assertTrue("the redirect opens this run's log", live.isFile)
    assertFalse("the live log is this run's alone", "the run that crashed" in live.readText())
  }

  @Test
  fun start_connectsToTheServerTheSpaceItWasHandedReported() = runBlocking {
    val connection = launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }.start(spaceOne)

    assertEquals(servingPort, connection.port)
    assertTrue(File(spaceOneDir(), "run/jpserver-1.json").isFile)
    assertFalse("base's run/ must stay untouched", File(baseDir, "run").exists())
  }

  @Test
  fun start_provisionsASpaceThatHoldsOnlyItsConfig() = runBlocking {
    launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }.start(spaceOne)

    listOf("home/jupydroid", "tmp", "pkgs", "pkgs-gnu").forEach { relative ->
      assertTrue("expected $relative under ${spaceOneDir()}", File(spaceOneDir(), relative).isDirectory)
    }
  }

  /** A Space extracted before the file existed gets it on its next start, not only at creation. */
  @Test
  fun start_writesTheSpacesPipConf() = runBlocking {
    launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }.start(spaceOne)

    assertTrue(File(spaceOneDir(), "usr/pip.conf").isFile)
  }

  /**
   * glibc's resolver reads `etc/resolv.conf`, which musl's cannot be redirected to - the file is
   * written on every start so a network change reaches the next kernel, the same freshness the
   * nameserver snapshot gives musl's (ADR-0166).
   */
  @Test
  fun start_writesTheSpacesGnuResolvConf() = runBlocking {
    launcherWith(dnsServers = listOf("8.8.8.8")) {
      FakeJupyterServerScript.listening(it, port = servingPort)
    }.start(spaceOne)

    assertEquals("nameserver 8.8.8.8\n", File(spaceOneDir(), "etc/resolv.conf").readText())
  }

  @Test
  fun start_runsTheServerInTheSpacesOwnWorkspace() = runBlocking {
    launcherWith { FakeJupyterServerScript.listening(it, port = servingPort) }.start(spaceOne)

    assertEquals("/home/jupydroid", File(spaceOneDir(), "run/cwd").readText().trim())
  }

  @Test
  fun start_reportsAFailureFromTheSpacesOwnLog() {
    val dying = launcherWith { FakeJupyterServerScript.dying(it, last = "space-1 went down") }

    val error = assertThrows(IllegalStateException::class.java) { runBlocking { dying.start(spaceOne) } }

    assertTrue(error.message!!, "space-1 went down" in error.message!!)
  }

  /**
   * A port the server reported but never answers is not a start. `jupyter_server` writes its runtime
   * file before the extension start hooks finish, so a client that trusts the file sends its first
   * request into a blocked event loop and waits out its read timeout (ADR-0193).
   */
  @Test
  fun start_failsWhenTheReportedPortNeverAnswers() {
    val silentPort = ServerSocket(0).use { it.localPort }
    val launcher = launcherWith(startTimeout = 1.seconds, stopTimeout = 100.milliseconds) {
      FakeJupyterServerScript.listening(it, port = silentPort)
    }

    val error = assertThrows(IllegalStateException::class.java) { runBlocking { launcher.start(spaceOne) } }

    assertTrue(error.message!!, "api/status" in error.message!!)
  }

  private fun spaceOneDir(): File = spaceDirIn(spacesDir, spaceOne.id).apply {
    mkdirs()
    File(this, "config.json").takeUnless { it.exists() }?.writeText("{}")
  }

  /** [installInterpreter] puts the fake server into space-1's root, where the launcher runs it. */
  private fun launcherWith(
    dnsServers: List<String> = emptyList(),
    startTimeout: Duration = 10.seconds,
    stopTimeout: Duration = 10.seconds,
    installInterpreter: (File) -> File,
  ): JupyterServerLauncher {
    installInterpreter(spaceOneDir())
    FakeSpaceShellScript.installIn(spaceOneDir())
    return launcherFor(dnsServers, startTimeout, stopTimeout)
  }

  /** The launcher those fakes run under; a test names only what it varies. */
  private fun launcherFor(
    dnsServers: List<String>,
    startTimeout: Duration,
    stopTimeout: Duration,
  ): JupyterServerLauncher = JupyterServerLauncher(
    sources = JupyterServerSpaceSources(
      runtimeFor = { space, settings ->
        SpaceRuntime(
          spaceDirIn(spacesDir, space.id),
          nativeDir,
          dnsServers = DnsServerSource { dnsServers },
          variables = settings.spaceProcessVariables(),
          terminalShell = settings.terminalShell,
        )
      },
      dirsFor = { space -> SpaceDirs(spaceDirIn(spacesDir, space.id)) },
      settingsFor = { spaceOneSettings },
      defaultKernelFor = { spaceOneDefaultKernel },
      mcpPortFor = { spaceOneMcpPort },
      debuggable = true,
    ),
    timeouts = JupyterServerTimeouts(startTimeout = startTimeout, stopTimeout = stopTimeout),
  )
}
