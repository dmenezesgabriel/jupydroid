@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import androidx.lifecycle.ViewModelStore
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeTerminalSettingsRepository
import com.jupydroid.app.domain.port.TerminalSession
import com.jupydroid.app.terminal.CellStyle
import com.jupydroid.app.terminal.TerminalPalette
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * The collaborators a terminal screen is built from are one value, and the view model that setup
 * builds is the one on that session, with that palette (ADR-0241).
 */
class TerminalPaneScreenSetupTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun theSameCollaboratorsTwiceAreOneValue() = runTest {
    val gateway = RecordingGateway()
    val settings = FakeTerminalSettingsRepository()

    val first = TerminalPaneScreenSetup(TerminalSession("1"), gateway, this, settings)
    val second = TerminalPaneScreenSetup(TerminalSession("1"), gateway, this, settings)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Each collaborator is part of the value: a screen on another session is not the same screen. */
  @Test
  fun everyCollaboratorIsInTheValue() = runTest {
    val gateway = RecordingGateway()
    val settings = FakeTerminalSettingsRepository()
    val base = TerminalPaneScreenSetup(TerminalSession("1"), gateway, this, settings)

    assertNotEquals(base, TerminalPaneScreenSetup(TerminalSession("2"), gateway, this, settings))
    assertNotEquals(base, TerminalPaneScreenSetup(TerminalSession("1"), RecordingGateway(), this, settings))
    assertNotEquals(base, TerminalPaneScreenSetup(TerminalSession("1"), gateway, TestScope(), settings))
    val otherSettings = FakeTerminalSettingsRepository()
    assertNotEquals(base, TerminalPaneScreenSetup(TerminalSession("1"), gateway, this, otherSettings))
  }

  /** Closing the tab ends the shell of the session the setup names, through the setup's own gateway. */
  @Test
  fun theViewModelItBuildsIsOnTheSetupsSession() = runTest {
    val gateway = RecordingGateway()
    val setup = TerminalPaneScreenSetup(TerminalSession("7"), gateway, this, FakeTerminalSettingsRepository())
    val store = ViewModelStore()
    store.put(TERMINAL_KEY, setup.terminalPaneViewModel(TerminalPalette.VS_CODE_DARK))

    store.clear()
    advanceUntilIdle()

    assertEquals(listOf(TerminalSession("7")), gateway.closed)
  }

  /** The palette the screen was given is the one the emulator draws with, not the dark default. */
  @Test
  fun theViewModelDrawsWithThePaletteItWasGiven() = runTest {
    val gateway = RecordingGateway()
    val setup = TerminalPaneScreenSetup(TerminalSession("1"), gateway, this, FakeTerminalSettingsRepository())
    val light = TerminalPalette.VS_CODE_LIGHT
    val dark = TerminalPalette.VS_CODE_DARK
    val background = CellStyle.COLOR_INDEX_BACKGROUND
    assertTrue(dark.at(background) != light.at(background))

    val viewModel = setup.terminalPaneViewModel(light)
    val emulator = viewModel.emulator
    val screen = emulator.screen
    val colors = screen.colors

    assertEquals(light.at(background), colors.at(background))
  }

  private companion object {
    const val TERMINAL_KEY = "terminal-7"
  }
}
