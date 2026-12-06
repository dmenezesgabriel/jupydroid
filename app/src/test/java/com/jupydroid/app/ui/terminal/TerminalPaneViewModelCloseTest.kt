@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.terminal

import androidx.lifecycle.ViewModelStore
import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * What closing a terminal tab owes the shell behind it - and what closing one does **not**.
 *
 * Two events look alike and are not: a tab *covered* by another disposes its composition (the
 * attach stops, the socket goes, and the server replays the session on the way back), while a tab
 * *closed* drops its entry from the back stack, which clears the entry's `ViewModelStore`
 * (`lifecycle-viewmodel-navigation3`'s `removeViewModelStoreOnPop`, true outside a configuration
 * change). Only the second is a close, and `onCleared` is the one callback the two cannot share.
 *
 * The store is what the app really has, so the cases clear a [ViewModelStore] rather than calling
 * `onCleared` by hand. VS Code ends the process when the terminal instance is disposed
 * (`src/vs/workbench/contrib/terminal/browser/terminalInstance.ts`); JupyterLab's default keeps the
 * session (`packages/terminal/src/tokens.ts`'s `shutdownOnClose: false`), which is the model this
 * item replaces, and IntelliJ's close terminates the process unless "leave running" is chosen
 * (`plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalTabCloseListener.kt`).
 */
class TerminalPaneViewModelCloseTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  /**
   * **`advanceUntilIdle` is the assertion's other half.** The close is launched on the application
   * scope because `ViewModel.clear()` cancels `viewModelScope` before `onCleared` runs; an
   * implementation that launched it on `viewModelScope` would leave [RecordingGateway.closed] empty
   * here and pass in no other way. Verified by emptying `onCleared`.
   */
  @Test
  fun aClosedTabsShellIsEnded() = runTest {
    val gateway = RecordingGateway()
    val store = ViewModelStore()
    store.put(TERMINAL_KEY, TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this))

    store.clear()
    advanceUntilIdle()

    assertEquals(listOf(TerminalSession("1")), gateway.closed)
  }

  /**
   * A covered tab's composition goes and its socket with it, and that must not end the shell: the
   * server keeps the pty and replays it to the next attach (`CLOSED-007`). This is the case a
   * `DisposableEffect` or the attach flow's own `finally` would break, which is why the close lives
   * on `onCleared` instead.
   */
  @Test
  fun aCoveredTabsShellIsNotEnded() = runTest {
    val gateway = RecordingGateway()
    val viewModel = TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this)
    val store = ViewModelStore()
    store.put(TERMINAL_KEY, viewModel)
    val attached = attachOn(viewModel)
    advanceUntilIdle()

    attached.cancel()
    advanceUntilIdle()

    assertTrue("the composition's collector was cancelled", gateway.attachWasCancelled)
    assertEquals("a covered tab is not a close", emptyList<TerminalSession>(), gateway.closed)
  }

  /**
   * The shell is ended on a best-effort basis, never at the cost of the app: a refused DELETE is
   * already "gone" for a 404 (`TerminalGateway.close`), and a network that went away leaves the pty
   * to exit on its own rather than crashing the process the close happened in.
   */
  @Test
  fun aRefusedCloseDoesNotCrash() = runTest {
    val gateway = RecordingGateway().apply { refuseClose = true }
    val store = ViewModelStore()
    store.put(TERMINAL_KEY, TerminalPaneViewModel(TerminalSession("1"), gateway, applicationScope = this))

    store.clear()
    advanceUntilIdle()

    assertEquals("the close was asked for", listOf(TerminalSession("1")), gateway.closed)
  }

  private companion object {
    /** The key `rememberViewModelStoreNavEntryDecorator` keys a tab's store by - any key does. */
    const val TERMINAL_KEY = "terminal-1"
  }
}
