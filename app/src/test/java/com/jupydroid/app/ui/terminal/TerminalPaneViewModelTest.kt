@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import androidx.compose.ui.unit.IntSize
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeTerminalGateway
import com.jupydroid.app.domain.port.TerminalEvent
import com.jupydroid.app.domain.port.TerminalSession
import com.jupydroid.app.terminal.CellStyle
import com.jupydroid.app.terminal.TerminalPalette
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TerminalPaneViewModelTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * The palette a caller passes is what the emulator actually draws with, not always
   * [com.jupydroid.app.terminal.TerminalPalette.REFERENCE] - `TerminalPaneScreen`'s own job is
   * picking [com.jupydroid.app.terminal.TerminalPalette.VS_CODE_DARK] or `_LIGHT` from the
   * system theme; this only has to prove the constructor still threads whatever it is given.
   */
  @Test
  fun threadsTheGivenPaletteIntoTheEmulator() = runTest {
    val gateway = FakeTerminalGateway()
    val viewModel =
      TerminalPaneViewModel(
        gateway.open(),
        gateway,
        spec = TerminalEmulatorSpec(palette = TerminalPalette.VS_CODE_LIGHT),
        applicationScope = this,
      )

    assertEquals(
      TerminalPalette.VS_CODE_LIGHT.at(CellStyle.COLOR_INDEX_BACKGROUND),
      viewModel.emulator.screen.colors.at(CellStyle.COLOR_INDEX_BACKGROUND),
    )
  }

  /**
   * `attach()` is a plain suspend function, not launched for the caller in
   * `init` - `TerminalPaneScreen`'s own `repeatOnLifecycle(STARTED)` is what launches it for real,
   * so every test below launches it explicitly, the same shape.
   */
  @Test
  fun becomesReadyOnceTheGatewaySignalsIt() = runTest {
    val gateway = FakeTerminalGateway()
    val viewModel = TerminalPaneViewModel(gateway.open(), gateway, applicationScope = this)
    attachOn(viewModel)

    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.ready)
  }

  /** [TerminalPaneViewModel.type] is the user's own keystrokes - sent, then read back through the emulator. */
  @Test
  fun typedTextIsSentAndComesBackOntoTheScreen() = runTest {
    val gateway = FakeTerminalGateway()
    val viewModel = TerminalPaneViewModel(gateway.open(), gateway, applicationScope = this)
    attachOn(viewModel)
    advanceUntilIdle()

    viewModel.type("ls\r\n")
    advanceUntilIdle()

    assertEquals("ls", firstRowOf(viewModel))
  }

  /**
   * The emulator's *own* replies - DA1 here - go back to the shell through `TerminalGateway.send`
   * exactly as typed text does, which is the binding `TerminalReplies`'s KDoc describes: an escape
   * sequence is consumed whole by the parser and never becomes a printable glyph, so
   * [firstRowOf]'s screen-reading trick from [typedTextIsSentAndComesBackOntoTheScreen] cannot
   * prove this - only what actually reached [TerminalGateway.send] can. [RecordingGateway] records
   * exactly that. Expected reply transcribed from `TerminalReportingTest.deviceAttributesReport`.
   */
  @Test
  fun theEmulatorsOwnRepliesAreSentBackToTheShell() = runTest {
    val gateway = RecordingGateway()
    val session = TerminalSession("1")
    val viewModel = TerminalPaneViewModel(session, gateway, applicationScope = this)
    attachOn(viewModel)
    advanceUntilIdle()

    // Standing in for a program's own stdout - `vim` and friends query the terminal this way,
    // over the same channel a shell prints anything else on.
    gateway.push(TerminalEvent.Output("$ESC[c"))
    advanceUntilIdle()

    assertEquals(listOf("$ESC[?64;1;2;6;9;15;18;21;22c"), gateway.sent)
  }

  @Test
  fun endingTheTerminalSurfacesItsReason() = runTest {
    val gateway = FakeTerminalGateway()
    val session = gateway.open()
    val viewModel = TerminalPaneViewModel(session, gateway, applicationScope = this)
    attachOn(viewModel)
    advanceUntilIdle()

    gateway.close(session)
    advanceUntilIdle()

    assertEquals("terminal ${session.name} was closed", viewModel.uiState.value.endedReason)
  }

  /**
   * "Disposal cancels the collection." `attach()` is a plain suspend function,
   * so cancelling whatever job is collecting it cancels the flow it is collecting the same way any
   * other suspend function's caller would - this proves this class's own half, not
   * `repeatOnLifecycle` itself, which is already-tested androidx machinery this class only calls
   * correctly rather than re-verifies.
   */
  @Test
  fun cancellingAttachsJobStopsTheCollection() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    val job = attachOn(viewModel)
    advanceUntilIdle()

    job.cancel()
    advanceUntilIdle()

    assertTrue("attach()'s own collection should have been cancelled", gateway.attachWasCancelled)
  }

  /**
   * The other half of "a re-attach replays scrollback": scrollback replay itself is the real
   * server's job (`RealTerminalGateway`/`TermSocket`'s own `read_buffer`, not testable against a
   * fake with no replay cache), so this proves what is this class's to prove - a second `attach()`
   * call after the first was cancelled collects fresh events exactly as the first one did, rather
   * than being left in some half-started state by the cancellation.
   */
  @Test
  fun reattachingAfterACancelCollectsFreshEvents() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    attachOn(viewModel).also { advanceUntilIdle() }.cancel()

    attachOn(viewModel)
    advanceUntilIdle()
    gateway.push(TerminalEvent.Ready)
    gateway.push(TerminalEvent.Output("ls"))
    advanceUntilIdle()

    assertTrue(viewModel.uiState.value.ready)
    assertEquals("ls", firstRowOf(viewModel))
  }

  /**
   * A device run found this, not a spec: terminado's own `read_buffer` replays the *whole*
   * session's history on every attach, not only what was missed while backgrounded
   * (`terminado/management.py`'s own comment: "historical messages for reconnection", a
   * `deque(maxlen=1000)`, not an incremental log) - so appending a re-attach's events straight
   * onto an emulator that already drew them once duplicated the screen
   *. A re-attach clears the screen and
   * scrollback first, so the replay becomes the sole source of truth instead of stacking onto
   * what backgrounding already left behind - provable against a fake by pushing the same content
   * twice, once per attach, the shape a real replay actually takes.
   */
  @Test
  fun reattachingClearsPriorContentBeforeTheReplay() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    // Cancelled before the re-attach below, matching real usage - exactly one collector of
    // `terminalGateway.attach` is ever active - and not merely left to leak: two live collectors
    // on the same flow would double-apply the second push regardless of this fix.
    val firstAttach = attachOn(viewModel)
    advanceUntilIdle()
    gateway.push(TerminalEvent.Ready)
    gateway.push(TerminalEvent.Output("hello"))
    advanceUntilIdle()
    assertEquals("hello", firstRowOf(viewModel))
    firstAttach.cancel()

    // Re-attach - backgrounding and foregrounding - then the "server" replays
    // the same history a real one would resend in full.
    attachOn(viewModel)
    advanceUntilIdle()
    gateway.push(TerminalEvent.Ready)
    gateway.push(TerminalEvent.Output("hello"))
    advanceUntilIdle()

    assertEquals("a re-attach's replay must not duplicate what is already drawn", "hello", firstRowOf(viewModel))
    assertEquals("", rowAt(viewModel, 1))
  }

  /**
   * A keystroke on a shell that already ended goes nowhere - the reference's own drop:
   * `_sendMessage` returns on `_isDisposed` (`packages/services/src/terminal/default.ts:106-108`),
   * and a browser `WebSocket.send` on a closed socket is already silent. [RecordingGateway]
   * records what a send *attempt* was, so a `send`/`resize` that still fires after `Ended` is
   * seen without needing the exception it throws on the real gateway to escape anywhere.
   */
  @Test
  fun aKeystrokeOnAnEndedShellReachesNoSocket() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    attachOn(viewModel)
    advanceUntilIdle()
    viewModel.resize(IntSize(80, 24), 10, 20)
    advanceUntilIdle()

    gateway.push(TerminalEvent.Ended("the shell exited"))
    advanceUntilIdle()
    viewModel.type("x")
    viewModel.typeCharacters("y")
    viewModel.resize(IntSize(120, 30), 10, 20)
    advanceUntilIdle()

    assertEquals("the shell exited", viewModel.uiState.value.endedReason)
    assertEquals("a send attempted after Ended reaches the socket: ${gateway.sent}", emptyList<String>(), gateway.sent)
    // The one resize before Ended stands; the one after does not.
    assertEquals(listOf(24 to 80), gateway.resized)
  }

  /**
   * The same drop against [FakeTerminalGateway], whose `send` on a closed terminal throws where
   * the recording one only counts - `send_failsWithTheReasonWhenTheSocketDiesBeforeSetup` is the
   * port's own contract for the refusal, so this proves it lands *not as a crash*.
   */
  @Test
  fun typingOnAClosedShellDoesNotThrow() = runTest {
    val gateway = FakeTerminalGateway()
    val session = gateway.open()
    val viewModel = TerminalPaneViewModel(session, gateway, applicationScope = this)
    attachOn(viewModel)
    advanceUntilIdle()

    gateway.close(session)
    advanceUntilIdle()

    viewModel.type("x")
    viewModel.typeCharacters("y")
    viewModel.resize(IntSize(120, 30), 10, 20)
    advanceUntilIdle()
  }
}
