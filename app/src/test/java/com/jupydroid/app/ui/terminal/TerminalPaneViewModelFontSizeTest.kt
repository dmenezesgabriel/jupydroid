@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeTerminalSettingsRepository
import com.jupydroid.app.domain.model.TerminalFontSize
import com.jupydroid.app.domain.model.TerminalSettings
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The terminal's font size: the stored value the UI state exposes, one step up or down
 * persisted per step, and the two ends of the range held.
 *
 * Split out of `TerminalPaneViewModelTest` once that file crossed the 500-line gate.
 */
class TerminalPaneViewModelFontSizeTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /** The screen's own state carries whatever the repository already held, not always the default. */
  @Test
  fun theUiStateExposesTheStoredFontSize() = runTest {
    val settings = FakeTerminalSettingsRepository(TerminalSettings(fontSizeSp = 20))
    val viewModel =
      TerminalPaneViewModel(
        TerminalSession("1"),
        RecordingGateway(),
        terminalSettingsRepository = settings,
        applicationScope = this,
      )

    advanceUntilIdle()

    assertEquals(20, viewModel.uiState.value.fontSizeSp)
  }

  @Test
  fun increaseFontSizeStepsUpAndPersists() = runTest {
    val settings = FakeTerminalSettingsRepository(TerminalSettings(fontSizeSp = 20))
    val viewModel =
      TerminalPaneViewModel(
        TerminalSession("1"),
        RecordingGateway(),
        terminalSettingsRepository = settings,
        applicationScope = this,
      )
    advanceUntilIdle()

    viewModel.changeFontSize(TerminalFontSize.STEP)
    advanceUntilIdle()

    assertEquals(22, viewModel.uiState.value.fontSizeSp)
    assertEquals(22, settings.observeSettings().first().fontSizeSp)
  }

  @Test
  fun decreaseFontSizeStepsDownAndPersists() = runTest {
    val settings = FakeTerminalSettingsRepository(TerminalSettings(fontSizeSp = 20))
    val viewModel =
      TerminalPaneViewModel(
        TerminalSession("1"),
        RecordingGateway(),
        terminalSettingsRepository = settings,
        applicationScope = this,
      )
    advanceUntilIdle()

    viewModel.changeFontSize(-TerminalFontSize.STEP)
    advanceUntilIdle()

    assertEquals(18, viewModel.uiState.value.fontSizeSp)
    assertEquals(18, settings.observeSettings().first().fontSizeSp)
  }

  /** JupyterLab's own `isEnabled` gate (`terminal-extension/src/index.ts:771`), reread as a clamp. */
  @Test
  fun increaseFontSizeStopsAtTheMaximum() = runTest {
    val settings = FakeTerminalSettingsRepository(TerminalSettings(fontSizeSp = TerminalFontSize.MAX))
    val viewModel =
      TerminalPaneViewModel(
        TerminalSession("1"),
        RecordingGateway(),
        terminalSettingsRepository = settings,
        applicationScope = this,
      )
    advanceUntilIdle()

    viewModel.changeFontSize(TerminalFontSize.STEP)
    advanceUntilIdle()

    assertEquals(TerminalFontSize.MAX, viewModel.uiState.value.fontSizeSp)
  }

  /** The same gate from the other side - `terminal-extension/src/index.ts:791`. */
  @Test
  fun decreaseFontSizeStopsAtTheMinimum() = runTest {
    val settings = FakeTerminalSettingsRepository(TerminalSettings(fontSizeSp = TerminalFontSize.MIN))
    val viewModel =
      TerminalPaneViewModel(
        TerminalSession("1"),
        RecordingGateway(),
        terminalSettingsRepository = settings,
        applicationScope = this,
      )
    advanceUntilIdle()

    viewModel.changeFontSize(-TerminalFontSize.STEP)
    advanceUntilIdle()

    assertEquals(TerminalFontSize.MIN, viewModel.uiState.value.fontSizeSp)
  }
}
