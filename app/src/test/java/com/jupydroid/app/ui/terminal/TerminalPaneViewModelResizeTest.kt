@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import androidx.compose.ui.unit.IntSize
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * Resizing the pane: the emulator's grid and the gateway's set size follow one size, an
 * unchanged size writes nothing, and a real change bumps the redraw so the canvas picks
 * the new grid up.
 *
 * Split out of `TerminalPaneViewModelTest` once that file crossed the 500-line gate;
 * `TerminalPaneViewModelFixture.kt` is what the terminal's suites share.
 */
class TerminalPaneViewModelResizeTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * A measured grid reaches both halves `TerminalGateway.resize`'s own KDoc names -
   * `emulator.resize` (what is drawn) and the wire `set_size` (what the pty is told), rows before
   * columns since that is the wire's own order, not a preference.
   */
  @Test
  fun resizeUpdatesTheEmulatorAndWritesTheGatewaysSetSize() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    advanceUntilIdle()

    assertEquals(80, viewModel.emulator.screen.columns)
    assertEquals(24, viewModel.emulator.screen.rows)
    assertEquals(listOf(24 to 80), gateway.resized)
  }

  /**
   * The regression this names: a recomposition that reports the same grid must not
   * write the wire again.
   */
  @Test
  fun resizeIsANoOpWhenTheGridSizeIsUnchanged() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    advanceUntilIdle()

    assertEquals("a repeated grid size must not write the wire a second time", 1, gateway.resized.size)
  }

  @Test
  fun resizeWritesAgainWhenTheGridSizeActuallyChanges() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()

    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    viewModel.resize(IntSize(40, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    advanceUntilIdle()

    assertEquals(listOf(24 to 80, 24 to 40), gateway.resized)
  }

  /**
   * `TerminalCanvas`'s own draw loop bounds itself to `screen.rows`/`columns` captured at its last
   * composition - only a fresh `key(state.redraw)` rebuild picks up what [TerminalEmulator.resize]
   * just mutated in place, the same reason every terminal `Output` event already bumps this.
   */
  @Test
  fun resizeBumpsRedrawSoTheCanvasPicksUpTheNewGrid() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()
    val before = viewModel.uiState.value.redraw

    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)

    assertEquals(before + 1, viewModel.uiState.value.redraw)
  }

  @Test
  fun resizeDoesNotBumpRedrawWhenTheGridSizeIsUnchanged() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    advanceUntilIdle()
    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)
    val afterFirst = viewModel.uiState.value.redraw

    viewModel.resize(IntSize(80, 24), cellWidthPixels = 10, cellHeightPixels = 20)

    assertEquals(afterFirst, viewModel.uiState.value.redraw)
  }
}
