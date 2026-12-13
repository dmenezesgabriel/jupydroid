@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a row shows of its install script: the bytes are loaded once for the expander, the
 * install runs exactly those bytes, a shell catalog probes its shells and offers no
 * script, and a script the port cannot read fails the row while the probe still answers.
 *
 * Split out of `CatalogInstallsViewModelTest` once that file crossed the 500-line gate.
 */
class CatalogInstallsScriptTest : CatalogInstallsFixture() {
  /** Opening also fetches each harness's install script - the bytes the expander shows before anything runs. */
  @Test
  fun openLoadsEachHarnesssScriptForTheExpander() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    CHAT_HARNESS_CATALOG.forEach { catalogHarness ->
      val expected = scripts.installScript(catalogHarness)
      assertEquals(CatalogScriptState.Ready(expected), model.row(catalogHarness.id).script)
    }
  }

  /**
   * The run's script is the string the row shows, not a second ask of the port: a port whose
   * answer changes per call would hand a re-fetch different bytes, and the row's are the ones
   * a person read.
   */
  @Test
  fun anInstallRunsTheScriptBytesTheRowShows() = runTest {
    val changing = FirstThenDifferentScripts()
    val model = CatalogInstallsViewModel(shell, changing, CHAT_HARNESS_CATALOG)
    shell.eventsFor = { run -> run.answerWith(install = ::cleanInstallEvents) }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val shown = (model.row("opencode").script as CatalogScriptState.Ready).text

    model.install(harness("opencode"))
    advanceUntilIdle()

    assertTrue(shell.runs.any { it.script == shown })
    assertTrue(shell.runs.none { it.script == "refetched-opencode" })
  }

  /** The same asks over the shell catalog: every catalog shell is probed in the given Space. */
  @Test
  fun aShellCatalogProbesItsShells() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(TERMINAL_SHELL_CATALOG, model.uiState.value.rows.map { it.entry })
    TERMINAL_SHELL_CATALOG.forEach { shellEntry ->
      val run = probeRunOf(shell, shellEntry)
      assertEquals(BASE_SPACE.id, run.spaceId)
      assertTrue(model.row(shellEntry.id).probe is CatalogProbeState.Answered)
    }
  }

  /** `sh` ships in the image - it is probed like any row but never read for a script. */
  @Test
  fun aNonInstallableEntryIsProbedAndOffersNoScript() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("sh").probe)
    assertEquals(CatalogScriptState.NotOffered, model.row("sh").script)
  }

  /** The image's own shell offers no install: `install` refuses it before asking the port. */
  @Test
  fun aNonInstallableEntryCannotBeInstalled() = runTest {
    val model = CatalogInstallsViewModel(shell, scripts, TERMINAL_SHELL_CATALOG)
    shell.eventsFor = { absentProbeEvents() }
    model.open(BASE_SPACE.id)
    advanceUntilIdle()
    val probes = shell.runs.size

    model.install(TERMINAL_SHELL_CATALOG.first { it.id == "sh" })
    advanceUntilIdle()

    assertEquals(probes, shell.runs.size)
  }

  /** A script the port cannot read fails its own row only - the probe still answers for the Space. */
  @Test
  fun aScriptThePortCannotReadFailsTheRowAndTheProbeStillAnswers() = runTest {
    val model = CatalogInstallsViewModel(shell, FailingInstallScripts("opencode"), CHAT_HARNESS_CATALOG)
    shell.eventsFor = { absentProbeEvents() }

    model.open(BASE_SPACE.id)
    advanceUntilIdle()

    val failed = model.row("opencode").script as CatalogScriptState.Failed
    assertTrue(failed.message.contains("opencode"))
    assertEquals(CatalogProbeState.Answered(CatalogPresence.NotInstalled), model.row("opencode").probe)
    assertTrue(model.row("claude-agent-acp").script is CatalogScriptState.Ready)
  }
}
