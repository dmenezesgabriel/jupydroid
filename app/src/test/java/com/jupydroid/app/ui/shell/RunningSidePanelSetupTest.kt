@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.shell

import com.jupydroid.app.Editor
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.RunningTab
import com.jupydroid.app.data.fake.FakeKernelSessions
import com.jupydroid.app.data.fake.FakeTerminalGateway
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test

/**
 * What one running panel is built from is one value when the same panel is wired twice.
 *
 * [RunningSidePanel] was told twelve things - five readings, five acts, its modifier and its view
 * model - and its readings travel as [RunningSidePanelSetup] while its acts travel as
 * [RunningSidePanelAsks] (ADR-0245, ADR-0241). The setup also hides which two of its members build
 * [RunningPanelViewModel], so the call site names each port once.
 *
 * ```
 * RunningSidePanel(setup = RunningSidePanelSetup(openTabs = listOf(…), …), asks = …)
 * ```
 */
class RunningSidePanelSetupTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun theSameDependenciesTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The open tabs are the shell's list and what the panel draws, so another list is another setup. */
  @Test
  fun anotherOpenTabListIsAnotherSetup() {
    assertNotEquals(setup(), setup(openTabs = listOf(RunningTab(Editor("other"), "other.ipynb"))))
  }

  /** Whether any open document owes a write decides the Save All control, so it is part of the setup. */
  @Test
  fun aDirtyWorkspaceIsAnotherSetup() {
    assertNotEquals(setup(), setup(saveAllEnabled = true))
  }

  /** The view model is built from the two ports the setup already holds, not named again at the call site. */
  @Test
  fun itsViewModelIsBuiltFromTheTwoPortsThePanelDraws() = runTest {
    terminalGateway.open(cwd = null)
    val viewModel = setup().runningPanelViewModel()

    viewModel.refresh()
    advanceUntilIdle()
    val state = viewModel.uiState
    val snapshot = state.value

    assertEquals(listOf(TerminalSession("1")), snapshot.terminals)
  }

  /** The five values one running panel hands its composable, rebuilt from the same references. */
  private fun setup(
    openTabs: List<RunningTab> = listOf(RunningTab(Editor("notes"), "notes.ipynb")),
    saveAllEnabled: Boolean = false,
  ) = RunningSidePanelSetup(
    kernelSessions = kernelSessions,
    terminalGateway = terminalGateway,
    openTabs = openTabs,
    saveAllEnabled = saveAllEnabled,
  )

  private val kernelSessions = FakeKernelSessions()
  private val terminalGateway = FakeTerminalGateway()
}
