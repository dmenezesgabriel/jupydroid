@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The modifier latches the extra-keys row drives: a tapped Ctrl converts one character, a
 * long press converts until toggled off, Alt prefixes the next character with escape, and
 * the UI state exposes what is armed.
 *
 * Split out of `TerminalPaneViewModelTest` once that file crossed the 500-line gate.
 */
class TerminalPaneViewModelInputTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun typingAfterATappedCtrlSendsTheControlByteNotTheLetter() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.tapModifier(TerminalModifierKey.CTRL)
    viewModel.typeCharacters("c")
    advanceUntilIdle()

    assertEquals(listOf("\u0003"), gateway.sent)
  }

  @Test
  fun aTappedCtrlLatchClearsAfterOneCharacter() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.tapModifier(TerminalModifierKey.CTRL)
    viewModel.typeCharacters("c")
    viewModel.typeCharacters("d")
    advanceUntilIdle()

    assertEquals(listOf("\u0003", "d"), gateway.sent)
  }

  @Test
  fun aLongPressedCtrlLatchConvertsEveryTypedCharacterUntilToggledOff() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.longPressModifier(TerminalModifierKey.CTRL)
    viewModel.typeCharacters("a")
    viewModel.typeCharacters("b")
    advanceUntilIdle()

    assertEquals(listOf("\u0001", "\u0002"), gateway.sent)
  }

  @Test
  fun aTappedAltPrefixesTheNextCharacterWithEscape() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.tapModifier(TerminalModifierKey.ALT)
    viewModel.typeCharacters("f")
    advanceUntilIdle()

    assertEquals(listOf("${ESC}f"), gateway.sent)
  }

  @Test
  fun theUiStateExposesTheCurrentLatches() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.tapModifier(TerminalModifierKey.CTRL)

    assertEquals(TerminalModifierLatch(isActive = true), viewModel.uiState.value.latches.ctrl)
  }

  @Test
  fun aTapOnAnActiveLatchDisarmsItWithoutTouchingTheNextCharacter() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.tapModifier(TerminalModifierKey.CTRL)
    viewModel.tapModifier(TerminalModifierKey.CTRL)
    viewModel.typeCharacters("c")
    advanceUntilIdle()

    assertEquals(listOf("c"), gateway.sent)
  }
}
