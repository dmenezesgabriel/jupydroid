package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one notebook entry asks of the shell is one value, and the acts it does not wire are one
 * value too.
 *
 * [EditorScreen] took nine acts beside its dependency set. They travel as `EditorScreenAsks`,
 * separate from `EditorScreenSetup` because the two change for different reasons - a new port does
 * not arrive with a new act (ADR-0239, ADR-0240). The value is built where the destination holds
 * every act, so two wirings of one entry compare equal.
 *
 * ```
 * EditorScreen(asks = EditorScreenAsks(onBack = { backStack.remove(editor) }, …), setup = …)
 * ```
 */
class EditorScreenAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * Five of the nine acts default to one no-op value, and a caller that wires only the required
   * four has to compare equal at every recomposition - otherwise the screen is reached whenever
   * the tab strip above it is.
   */
  @Test
  fun theActsNoCallerGaveAreTheSameValueEveryTime() {
    assertEquals(requiredOnly(), requiredOnly())
  }

  /**
   * A side panel's activation is null where the shell has no side area, and its presence is what
   * puts the table of contents button and the debugger's row on screen.
   */
  @Test
  fun anOfferedPanelIsAnotherValueThanNone() {
    assertNotEquals(asks(), asks(tableOfContents = { }))
    assertNotEquals(asks(), asks(debugger = { }))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    assertNotEquals(asks(onSaveAs = { }), asks(onSaveAs = { }))
  }

  /** The nine acts one notebook entry asks the shell, rebuilt from the same references. */
  private fun asks(
    tableOfContents: (() -> Unit)? = null,
    debugger: (() -> Unit)? = null,
    onSaveAs: () -> Unit = saveAs,
  ) = EditorScreenAsks(
    onShowTableOfContents = tableOfContents,
    onShowDebugger = debugger,
    onGoToFolder = goToFolder,
    onBack = back,
    onSaveAs = onSaveAs,
  )

  /** The four acts with no default: the two panels, the folder browse and the way out. */
  private fun requiredOnly(tableOfContents: (() -> Unit)? = null, debugger: (() -> Unit)? = null) = EditorScreenAsks(
    onShowTableOfContents = tableOfContents,
    onShowDebugger = debugger,
    onGoToFolder = goToFolder,
    onBack = back,
  )

  private val goToFolder: (String) -> Unit = { }
  private val back: () -> Unit = { }
  private val saveAs: () -> Unit = { }
}
