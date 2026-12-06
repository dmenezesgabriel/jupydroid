package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The bare-`pip` notice: an interactive shell's `pip` passes pip's own output and exit code
 * through, and after an install or uninstall that changed the terminal's user base prints the one
 * command that installs for the notebook's kernel - never for a query, a pipe, a Space whose
 * default kernel is the musl `python3`, or an activated project.
 *
 * The shell is run under `script`, which gives it the pty the notice's `[ -t 1 ]` gate needs; the
 * asset is the image's own POSIX script, run against a throwaway user base and a fake `pip`.
 */
class PipHintShellTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val asset = File("src/main/assets/space-tools/pip-hint.sh").absoluteFile
  private val site: File by lazy { File(tempFolder.root, "pkgs/lib/python3.12/site-packages").apply { mkdirs() } }

  @Before
  fun onlyWhereAPtyCanBeMade() {
    assumeTrue("no 'script' on this host, so no pty to test the [ -t 1 ] gate with", scriptAvailable)
  }

  @Test
  fun anInstallThatChangedTheUserBasePrintsTheKernelsCommand() {
    val output = shell("pip install tabulate", touchSite = true)

    assertTrue(output, output.contains("PIP-OUT install tabulate"))
    assertTrue(output, output.contains("installed into the terminal's Python, not the notebook's kernel."))
    assertTrue(output, output.contains("Run: jupydroid-env pip install tabulate"))
    assertTrue(output, output.contains("rc=0"))
  }

  @Test
  fun anInstallThatChangedNothingPrintsNoNotice() {
    val output = shell("pip install tabulate", touchSite = false)

    assertTrue(output, output.contains("PIP-OUT install tabulate"))
    assertFalse(output, output.contains("Run:"))
  }

  @Test
  fun aQueryPrintsNoNotice() {
    val output = shell("pip --version", touchSite = false)

    assertTrue(output, output.contains("PIP-OUT --version"))
    assertFalse(output, output.contains("Run:"))
  }

  /** stdout redirected to a file is not a terminal; the shipped `pip install uv` flow is this shape. */
  @Test
  fun anInstallIntoAFilePrintsNoNotice() {
    val redirected = File(tempFolder.root, "pip.txt")

    val output = shell("pip install tabulate > '${redirected.path}' 2>&1", touchSite = true)

    assertFalse(output, output.contains("Run:"))
    val written = redirected.readText()
    assertTrue(written, written.contains("PIP-OUT install tabulate"))
    assertFalse(written, written.contains("Run:"))
  }

  @Test
  fun theSettingTurnsItOff() {
    val output = shell("pip install tabulate", touchSite = true, extraEnvironment = mapOf("JUPYDROID_PIP_HINT" to "0"))

    assertFalse(output, output.contains("Run:"))
  }

  /** A Space whose default kernel is the musl python3: bare pip already installs for it. */
  @Test
  fun aMuslDefaultKernelPrintsNoNotice() {
    val output = shell(
      "pip install tabulate",
      touchSite = true,
      extraEnvironment = mapOf("JUPYDROID_DEFAULT_KERNEL_IS_GNU" to "0"),
    )

    assertFalse(output, output.contains("Run:"))
  }

  /** Inside an activated project the environment's own pip is the kernel's; there is nothing to redirect. */
  @Test
  fun anActivatedEnvironmentPrintsNoNotice() {
    val output = shell("pip install tabulate", touchSite = true, extraEnvironment = mapOf("VIRTUAL_ENV" to "/tmp/venv"))

    assertFalse(output, output.contains("Run:"))
  }

  @Test
  fun pipsExitCodePassesThrough() {
    val output = shell("pip install tabulate", touchSite = true, extraEnvironment = mapOf("FAKE_PIP_EXIT" to "3"))

    assertTrue(output, output.contains("rc=3"))
    assertTrue(output, output.contains("Run: jupydroid-env pip install tabulate"))
  }

  private fun shell(command: String, touchSite: Boolean, extraEnvironment: Map<String, String> = emptyMap()): String {
    val fakeBin = fakePip()
    val body = "exec 2>&1; . \"${asset.path}\"; $command; echo rc=\$?"
    val process = startScript(body, touchSite, extraEnvironment, fakeBin)
    val stream = process.inputStream
    val output = String(stream.readAllBytes(), Charsets.UTF_8)
    assertEquals(output, 0, process.waitFor())
    return output
  }

  /**
   * The notice's gates belong to the Space's shell, not to whatever started this test: the
   * unit-test hook runs Gradle under `uv run`, whose VIRTUAL_ENV (`.pre-commit-config.yaml`) would
   * answer for a shell no Space has and silence the notice every time. Each case puts back the
   * ones it is about.
   */
  private fun clearInheritedGates(environment: MutableMap<String, String>) {
    environment.remove("VIRTUAL_ENV")
    environment.remove("JUPYDROID_PIP_HINT")
    environment.remove("__jupydroid_project_environment")
  }

  private fun fakePip(): File {
    val fakeBin = File(tempFolder.root, "bin")
    fakeBin.mkdirs()
    val pip = File(fakeBin, "pip")
    pip.writeText(FAKE_PIP)
    pip.setExecutable(true)
    return fakeBin
  }

  private fun startScript(
    body: String,
    touchSite: Boolean,
    extraEnvironment: Map<String, String>,
    fakeBin: File,
  ): Process {
    val builder = ProcessBuilder("script", "-q", "-e", "-c", body, "/dev/null")
    builder.redirectErrorStream(true)
    val environment = builder.environment()
    clearInheritedGates(environment)
    environment.put("JUPYDROID_DEFAULT_KERNEL_IS_GNU", "1")
    environment.putAll(extraEnvironment)
    environment.put("PATH", "${fakeBin.path}:${System.getenv("PATH")}")
    val userBase = File(tempFolder.root, "pkgs")
    environment.put("PYTHONUSERBASE", userBase.path)
    environment.put("SITE", site.path)
    environment.put(
      "FAKE_PIP_TOUCH",
      when (touchSite) {
        true -> "1"
        false -> "0"
      },
    )
    return builder.start()
  }

  private companion object {
    const val FAKE_PIP = """#!/bin/sh
echo "PIP-OUT ${'$'}*"
if [ "${'$'}{FAKE_PIP_TOUCH:-0}" = 1 ]; then
  : > "${'$'}SITE/package-${'$'}${'$'}"
  # The change is stated rather than left to the clock: a directory made and written in the same
  # filesystem timestamp tick reads as unchanged, and a real install takes longer than that tick.
  touch -m -d @4102444800 "${'$'}SITE"
fi
exit "${'$'}{FAKE_PIP_EXIT:-0}"
"""

    /** `script` is the pty this test needs; a host without it cannot answer the question and skips. */
    val scriptAvailable: Boolean by lazy {
      val process = ProcessBuilder("script", "--version").start()
      process.waitFor() == 0
    }
  }
}
