@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.domain.port.SessionType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/**
 * The console a notebook opens: it shares the session the notebook already holds rather than
 * reconnecting, and it declares itself a console session when it is the one that connects.
 */
class EditorConsoleAttachTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * `attachConsole()` is `console:inject`'s own "find the tracked session and inject into
   * it" (`console-extension/src/index.ts:1294-1338`) - the notebook hands a Console a session
   * already open rather than making it ask the gateway for one of its own.
   */
  @Test
  fun kernel_attachConsoleSharesTheOpenSessionWithoutReconnecting() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway))
    viewModel.kernel.runCell(codeCell)
    advanceUntilIdle()
    assertEquals(1, gateway.connectCount)

    val consoleSession = viewModel.kernel.attachConsole()
    consoleSession.reopeningIfStale { }

    assertEquals("a pre-attached session must not connect again", 1, gateway.connectCount)
  }

  /**
   * When the console's copy does have to connect - the notebook had no session yet, or a stale
   * one is reopened - its POST declares `type: 'console'`, what the reference's own
   * `SessionContext` for a console carries (`packages/console/src/panel.ts:71`). The server
   * applies it only on creation, so an existing notebook session on the path is unaffected.
   */
  @Test
  fun kernel_attachConsoleDeclaresAConsoleSessionWhenItConnects() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel = loadedEditor(EditorSetup(gateway = gateway))

    viewModel.kernel.attachConsole().open()
    advanceUntilIdle()

    assertEquals(listOf(SessionType.CONSOLE), gateway.connectedSessionTypes)
  }
}
