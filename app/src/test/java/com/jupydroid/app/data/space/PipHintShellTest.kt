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
 * The bare-`pip` notice: an interactive shell's `pip` passes pip's own output through, prints the
 * one command that installs for the notebook's kernel after an install or uninstall that changed
 * the terminal's user base, and completes for the kernel the verb the terminal's own interpreter
 * could not do - never for a query, a pipe, a Space whose default kernel is the musl `python3`, or
 * an activated project.
 *
 * The shell is run under `script`, which gives it the pty the notice's `[ -t 1 ]` gate needs; the
 * asset is the image's own POSIX script, run against a throwaway user base, a fake `pip` and a fake
 * `jupydroid-env`.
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

  /** A failed install installed nothing, so the same command is completed for the kernel. */
  @Test
  fun aFailedInstallIsCompletedForTheKernel() {
    val output = shell("pip install streamlit", touchSite = false, extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1"))

    assertTrue(output, output.contains("PIP-OUT install streamlit"))
    assertTrue(output, output.contains("could not be installed into the terminal's Python."))
    assertTrue(output, output.contains("Installing it for the notebook's kernel instead."))
    assertTrue(output, output.contains("KERNEL-PIP install streamlit"))
    assertTrue(output, output.contains("rc=0"))
    assertFalse(output, output.contains("Run:"))
  }

  /** The command a person sees succeed or fail is the kernel's once the terminal's pip has failed. */
  @Test
  fun theKernelsStatusIsTheStatusOfACompletedInstall() {
    val output = shell(
      "pip install duckdbzz",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1", "FAKE_KERNEL_PIP_EXIT" to "4"),
    )

    assertTrue(output, output.contains("KERNEL-PIP install duckdbzz"))
    assertTrue(output, output.contains("rc=4"))
  }

  /** The retry can put a package in a base bare `pip` cannot remove; asking again removes it. */
  @Test
  fun anUninstallThatRemovedNothingIsCompletedForTheKernel() {
    val output = shell("pip uninstall streamlit", touchSite = false)

    assertTrue(output, output.contains("uninstalled nothing from the terminal's Python."))
    assertTrue(output, output.contains("Uninstalling it from the notebook's kernel instead."))
    assertTrue(output, output.contains("KERNEL-PIP uninstall streamlit"))
    assertTrue(output, output.contains("rc=0"))
  }

  /**
   * A person answering `n` to pip's own prompt removed nothing either, but pip reports the package
   * as installed: the kernel must not be asked the same question again.
   */
  @Test
  fun aDeclinedUninstallOfAPackageTheTerminalHasAsksTheKernelNothing() {
    val output = shell(
      "pip uninstall tabulate",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_PRESENT" to "tabulate"),
    )

    assertTrue(output, output.contains("PIP-OUT uninstall tabulate"))
    assertFalse(output, output.contains("KERNEL-PIP"))
    assertFalse(output, output.contains("uninstalled nothing from the terminal's Python."))
    assertTrue(output, output.contains("rc=0"))
  }

  /** One package of several present is still a decision the person made about the list. */
  @Test
  fun aDeclinedUninstallWithOnePackagePresentAsksTheKernelNothing() {
    val output = shell(
      "pip uninstall tabulate streamlit",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_PRESENT" to "tabulate"),
    )

    assertFalse(output, output.contains("KERNEL-PIP"))
    assertTrue(output, output.contains("rc=0"))
  }

  /** A requirement file's list is pip's to read; the completion does not guess at it. */
  @Test
  fun anUninstallFromARequirementFileIsNotCompleted() {
    val output = shell("pip uninstall -r requirements.txt", touchSite = false)

    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  @Test
  fun anUninstallThatRemovedSomethingOnlyNamesTheKernelsCommand() {
    val output = shell(
      "pip uninstall tabulate",
      touchSite = true,
      extraEnvironment = mapOf("FAKE_PIP_PRESENT" to "tabulate"),
    )

    assertTrue(output, output.contains("Run: jupydroid-env pip uninstall tabulate"))
    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  /** A successful install stays where ADR-0011 measured it, and the notice speaks, not the retry. */
  @Test
  fun aSuccessfulInstallNeverReachesTheKernel() {
    val output = shell("pip install tabulate", touchSite = true)

    assertTrue(output, output.contains("Run: jupydroid-env pip install tabulate"))
    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  /** stdout redirected to a file is the shipped `pip install uv` shape: the whole retry is off. */
  @Test
  fun aFailedInstallWithOutputRedirectedIsNotCompleted() {
    val redirected = File(tempFolder.root, "pip.txt")

    val output = shell(
      "pip install streamlit > '${redirected.path}' 2>&1",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1"),
    )

    val written = redirected.readText()

    assertFalse(output, output.contains("KERNEL-PIP"))
    assertFalse(written, written.contains("KERNEL-PIP"))
  }

  @Test
  fun theSettingTurnsTheCompletionOff() {
    val output = shell(
      "pip install streamlit",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1", "JUPYDROID_PIP_HINT" to "0"),
    )

    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  /** With the musl `python3` as the default kernel, the retry would be the same interpreter. */
  @Test
  fun aMuslDefaultKernelCompletesNothing() {
    val output = shell(
      "pip install streamlit",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1", "JUPYDROID_DEFAULT_KERNEL_IS_GNU" to "0"),
    )

    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  @Test
  fun anActivatedEnvironmentCompletesNothing() {
    val output = shell(
      "pip install streamlit",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1", "VIRTUAL_ENV" to "/tmp/venv"),
    )

    assertFalse(output, output.contains("KERNEL-PIP"))
  }

  /**
   * A project environment is entered by the shell hook, which sets its own variable rather than
   * VIRTUAL_ENV, so a failed install inside it is the project's business and is not completed.
   */
  @Test
  fun aProjectEnvironmentCompletesNothing() {
    val output = shell(
      "pip install streamlit",
      touchSite = false,
      extraEnvironment = mapOf("FAKE_PIP_EXIT" to "1", "__jupydroid_project_environment" to "/root/project/.venv"),
    )

    assertFalse(output, output.contains("KERNEL-PIP"))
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
    val helper = File(fakeBin, "jupydroid-env")
    helper.writeText(FAKE_KERNEL_PIP)
    helper.setExecutable(true)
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
# `show` is the question the completion asks: which packages the terminal's Python has.
if [ "${'$'}1" = show ]; then
  case ",${'$'}{FAKE_PIP_PRESENT:-}," in
    *",${'$'}2,"*) echo "Name: ${'$'}2"; exit 0 ;;
  esac
  exit 1
fi
echo "PIP-OUT ${'$'}*"
if [ "${'$'}{FAKE_PIP_TOUCH:-0}" = 1 ]; then
  : > "${'$'}SITE/package-${'$'}${'$'}"
  # The change is stated rather than left to the clock: a directory made and written in the same
  # filesystem timestamp tick reads as unchanged, and a real install takes longer than that tick.
  touch -m -d @4102444800 "${'$'}SITE"
fi
exit "${'$'}{FAKE_PIP_EXIT:-0}"
"""

    /** The Space's own helper, at the path the image installs it to; the retry's observable half. */
    const val FAKE_KERNEL_PIP = """#!/bin/sh
shift
echo "KERNEL-PIP ${'$'}*"
exit "${'$'}{FAKE_KERNEL_PIP_EXIT:-0}"
"""

    /** `script` is the pty this test needs; a host without it cannot answer the question and skips. */
    val scriptAvailable: Boolean by lazy {
      val process = ProcessBuilder("script", "--version").start()
      process.waitFor() == 0
    }
  }
}
