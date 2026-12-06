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

  /** The PATH an unactivated shell has: this test's fake `jupydroid-env` first, then the host's. */
  private val pathBefore: String by lazy {
    val fakeBin = File(tempFolder.root, "bin").apply { mkdirs() }
    File(fakeBin, "jupydroid-env").apply {
      writeText("#!/bin/sh\nexit 0\n")
      setExecutable(true)
    }
    "${fakeBin.path}:${System.getenv("PATH")}"
  }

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

  /**
   * A gnu project whose `.venv` has the wrapper dir the sync would write - the hook's job is the
   * PATH and the prompt, and the fake `jupydroid-env` on PATH answers the sync.
   */
  private fun gnuProject(): File {
    val project = File(tempFolder.root, "hello").apply { mkdirs() }
    val venv = File(project, ".venv").apply { mkdirs() }
    File(venv, "pyvenv.cfg").writeText("home = /opt/gnu/python/bin\nexecutable = /opt/gnu/python/bin/python3.12\n")
    File(venv, ".jupydroid/bin").mkdirs()
    return project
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
