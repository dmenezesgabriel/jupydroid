package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The project-environment shell hook: the `cd` that activates a gnu `.venv`, the prompt that names
 * it, and the way out.
 *
 * The hook is sourced by an interactive `sh` (`ENV`) and by zsh's `/etc/zsh/zshrc.d` drop-in; it
 * puts the environment's wrapper dir first on `PATH` and prefixes `PS1`/`PROMPT`, so nothing else
 * in the shell changes - `apk`, `busybox`, the musl `python3` and `jupyter` still resolve to the
 * image. Run here with the host's `sh` against a throwaway project; the JVM needs no Space to see
 * what the hook sets.
 */
class ProjectEnvHookTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val hook = File("src/main/assets/space-tools/project-env.sh").absoluteFile

  private val fakeEnv: FakeJupydroidEnv by lazy { FakeJupydroidEnv(File(tempFolder.root, "bin")) }

  /** The PATH an unactivated shell has: this test's fake `jupydroid-env` first, then the host's. */
  private val pathBefore: String
    get() = "${fakeEnv.path}:${System.getenv("PATH")}"

  @Test
  fun activation_putsTheEnvironmentsWrappersFirstAndMarksThePrompt() {
    val project = gnuProject()

    val output = linesOf(shell("i", "cd ${project.path}; echo \"\$PATH\"; echo \"\$PS1\""))
    val path = output[output.size - 2]
    val prompt = output.last()

    assertEquals("${project.path}/.venv/.jupydroid/bin:$pathBefore", path)
    assertEquals("(hello) PROMPT$ ", prompt)
  }

  @Test
  fun leavingTheProject_restoresThePathAndThePrompt() {
    val project = gnuProject()

    val output = linesOf(shell("i", "cd ${project.path}; cd /tmp; echo \"\$PATH\"; echo \"\$PS1\""))
    val path = output[output.size - 2]
    val prompt = output.last()

    assertEquals(pathBefore, path)
    assertEquals("PROMPT$ ", prompt)
  }

  @Test
  fun aSubfolderOfTheProjectActivatesTheSameEnvironment() {
    val project = gnuProject()
    File(project, "notebooks").mkdirs()

    val path = linesOf(shell("i", "cd ${project.path}/notebooks; echo \"\$PATH\"")).last()

    assertTrue(path, path.startsWith("${project.path}/.venv/.jupydroid/bin:"))
  }

  /** `ENV` is read by an interactive shell alone; a script or a pipe must stay the Space's. */
  @Test
  fun aNonInteractiveShellNeverActivates() {
    val project = gnuProject()

    val path = linesOf(shell("", "cd ${project.path}; echo \"\$PATH\"")).last()

    assertEquals(pathBefore, path)
  }

  @Test
  fun theSettingTurnsItOff() {
    val project = gnuProject()

    val path = linesOf(
      shell("i", "cd ${project.path}; echo \"\$PATH\"", extraEnvironment = mapOf("JUPYDROID_PROJECT_ENV" to "0")),
    ).last()

    assertEquals(pathBefore, path)
  }

  /** A project nobody has entered yet has no wrappers; the first `cd` syncs them, once. */
  @Test
  fun aProjectWithNoMirrorYet_syncsOnceAndActivates() {
    val project = gnuProject(withMirror = false)

    val path = linesOf(shell("i", "cd ${project.path}; echo \"\$PATH\"")).last()

    assertEquals(listOf("sync ${project.path}/.venv"), fakeEnv.syncs())
    assertEquals("${project.path}/.venv/.jupydroid/bin:$pathBefore", path)
  }

  /**
   * The report's environment: made by an APK that predates the activation rewrite, so its mirror
   * is newer than its own `bin` and its `activate` is still CPython's own. Nothing but a sync
   * repairs it, and the timestamps cannot see it - so the hook asks the helper, which owns the
   * rule, rather than deciding from timestamps alone.
   */
  @Test
  fun anEnvironmentMadeBeforeTheRewrite_isRepairedOnTheFirstEntry() {
    val project = gnuProject()
    fakeEnv.needsSync(true)

    val output = linesOf(shell("i", "cd ${project.path}; echo \"\$PATH\"; echo \"\$PS1\""))

    assertEquals(listOf("sync ${project.path}/.venv"), fakeEnv.syncs())
    assertEquals("${project.path}/.venv/.jupydroid/bin:$pathBefore", output[output.size - 2])
    assertEquals("(hello) PROMPT$ ", output.last())
  }

  /** An environment the helper calls current is entered without a sync: the ask is the whole cost. */
  @Test
  fun aCurrentEnvironment_isEnteredWithoutASync() {
    val project = gnuProject()

    val path = linesOf(shell("i", "cd ${project.path}; echo \"\$PATH\"")).last()

    assertEquals(emptyList<String>(), fakeEnv.syncs())
    assertTrue(path, path.startsWith("${project.path}/.venv/.jupydroid/bin:"))
  }

  /** Leaving and re-entering an unchanged environment must not pay for a sync that has nothing to do. */
  @Test
  fun aSecondCdIntoTheSameEnvironment_doesNotSyncAgain() {
    val project = gnuProject(withMirror = false)

    val path = linesOf(shell("i", "cd ${project.path}; cd ..; cd ${project.path}; echo \"\$PATH\"")).last()

    assertEquals(1, fakeEnv.syncCount())
    assertTrue(path, path.startsWith("${project.path}/.venv/.jupydroid/bin:"))
  }

  /** A sync that fails activates nothing: the shell keeps its PATH and prompt and shows why. */
  @Test
  fun aFailedSync_activatesNothingAndTheNextCdRetries() {
    val project = gnuProject(withMirror = false)
    fakeEnv.answer(status = 1, message = "the environment's interpreter is gone")

    val output = linesOf(
      shell("i", "cd ${project.path}; echo \"PATH=\$PATH\"; echo \"PS1=\$PS1\"; cd ..; cd ${project.path}"),
    )

    assertTrue(output.toString(), output.contains("the environment's interpreter is gone"))
    assertTrue(output.toString(), output.contains("PATH=$pathBefore"))
    assertTrue(output.toString(), output.contains("PS1=PROMPT$ "))
    assertEquals(2, fakeEnv.syncCount())
  }

  /** An environment whose own `bin` changed since the last sync is wrapped again on the next entry. */
  @Test
  fun anEnvironmentWhoseBinIsNewerThanItsMirror_syncsAgain() {
    val project = gnuProject()
    val venv = File(project, ".venv")
    val bin = File(venv, "bin").apply { mkdirs() }
    assertTrue(bin.setLastModified(File(venv, ".jupydroid/bin").lastModified() + 5_000))

    val path = linesOf(shell("i", "cd ${project.path}; echo \"\$PATH\"")).last()

    assertEquals(1, fakeEnv.syncCount())
    assertTrue(path, path.startsWith("${project.path}/.venv/.jupydroid/bin:"))
  }

  /**
   * A gnu project, optionally already holding the wrapper dir the sync would write. The hook's job
   * is the PATH, the prompt and deciding when to sync; [FakeJupydroidEnv] answers the sync.
   */
  private fun gnuProject(withMirror: Boolean = true): File {
    val project = File(tempFolder.root, "hello").apply { mkdirs() }
    val venv = File(project, ".venv").apply { mkdirs() }
    File(venv, "pyvenv.cfg").writeText("home = /opt/gnu/python/bin\nexecutable = /opt/gnu/python/bin/python3.12\n")
    if (withMirror) File(venv, ".jupydroid/bin").mkdirs()
    return project
  }

  /**
   * The Space's `jupydroid-env` as the hook's PATH resolves it: every call is appended to `calls`,
   * `needs-sync` answers from the environment's own timestamps (or the rewrite a case plants), a
   * sync writes the mirror a successful one would, and [answer] states the status and the stderr
   * message a case is about. The rest of the real script is not the hook's business - the rule
   * itself is [JupydroidEnvSyncTest]'s.
   */
  private class FakeJupydroidEnv(val bin: File) {
    val path: String get() = bin.path
    val calls = File(bin.parentFile, "jupydroid-env.calls")
    private val messageFile = File(bin, "message.txt")

    /** Set by [needsSync]: an environment whose activation predates the rewrite, whatever its times. */
    private val unrewritten = File(bin.parentFile, "needs-sync.flag")

    init {
      bin.mkdirs()
      answer()
    }

    /** Every sync the hook asked for, in order - the verb a case counts. */
    fun syncs(): List<String> = recorded().filter { it.startsWith("sync ") }

    fun syncCount(): Int = syncs().size

    /** What `needs-sync` answers about the activation: `true` is the environment made before it. */
    fun needsSync(needsIt: Boolean) {
      unrewritten.delete()
      if (needsIt) unrewritten.writeText("")
    }

    /** What the next call answers; a case that needs a failure says so before its shell runs. */
    fun answer(status: Int = 0, message: String = "") {
      messageFile.writeText(message)
      if (message.isNotEmpty()) messageFile.appendText("\n")
      File(bin, "jupydroid-env").apply {
        writeText(fakeScript(status))
        setExecutable(true)
      }
    }

    /** The fake's whole behaviour: one line per verb it answers, and the case's status and message. */
    private fun fakeScript(status: Int): String =
      """
      #!/bin/sh
      echo "${'$'}*" >> '${calls.path}'
      if [ "${'$'}1" = needs-sync ]; then
        if [ -f '${unrewritten.path}' ]; then exit 0; fi
        if [ ! -d "${'$'}2/.jupydroid/bin" ] || [ "${'$'}2/bin" -nt "${'$'}2/.jupydroid/bin" ]; then exit 0; fi
        exit 1
      fi
      if [ "${'$'}1" = sync ] && [ $status -eq 0 ]; then mkdir -p "${'$'}2/.jupydroid/bin"; fi
      if [ -s '${messageFile.path}' ]; then cat '${messageFile.path}' >&2; fi
      exit $status
      """.trimIndent() + "\n"

    fun recorded(): List<String> {
      if (!calls.isFile) return emptyList()
      return calls.readLines()
    }
  }

  /** The shell's output, minus the empty strings a trailing newline leaves; trailing spaces stay. */
  private fun linesOf(output: String): List<String> {
    val lines = output.split("\n")
    return lines.filter(String::isNotEmpty)
  }

  private fun shell(
    interactiveFlag: String,
    body: String,
    extraEnvironment: Map<String, String> = emptyMap(),
  ): String {
    val process = startShell(interactiveFlag, body, extraEnvironment)
    val stream = process.inputStream
    val output = String(stream.readAllBytes(), Charsets.UTF_8)
    assertEquals(output, 0, process.waitFor())
    return output
  }

  private fun startShell(interactiveFlag: String, body: String, extraEnvironment: Map<String, String>): Process {
    val command = buildList {
      add("sh")
      if (interactiveFlag.isNotEmpty()) add("-$interactiveFlag")
      add("-c")
      add(". '${hook.path}'; $body")
    }
    val builder = ProcessBuilder(command)
    builder.redirectErrorStream(true)
    putEnvironment(builder, extraEnvironment)
    return builder.start()
  }

  private fun putEnvironment(builder: ProcessBuilder, extraEnvironment: Map<String, String>) {
    val environment = builder.environment()
    environment.putAll(extraEnvironment)
    environment.put("PATH", pathBefore)
    environment.put("PS1", "PROMPT\$ ")
  }
}
