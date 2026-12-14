package com.jupydroid.app.ui.fileeditor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one plain-file entry asks of the shell is one value, and the acts it does not wire are one
 * value too.
 *
 * [FileEditorScreen] took four acts beside its dependency set. They travel as
 * [FileEditorScreenAsks], separate from [FileEditorScreenSetup] for the reason the notebook's do -
 * a new port does not arrive with a new act (ADR-0239, ADR-0240) - and the one act every caller
 * wires, the way out, is the only field without a default.
 *
 * ```
 * FileEditorScreen(asks = FileEditorScreenAsks(onBack = { backStack.remove(file) }), setup = …)
 * ```
 */
class FileEditorScreenAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * Three of the four acts default to one no-op value, and a caller that wires only the way out has
   * to compare equal at every recomposition - otherwise the screen is reached whenever the tab
   * strip above it is.
   */
  @Test
  fun theActsNoCallerGaveAreTheSameValueEveryTime() {
    assertEquals(FileEditorScreenAsks(onBack = onBack), FileEditorScreenAsks(onBack = onBack))
  }

  /** Each act a caller does wire is a fact of its own, not something the holder averages away. */
  @Test
  fun aWiredActIsAnotherValueThanNone() {
    assertNotEquals(asks(), asks(onGoToFolder = {}))
    assertNotEquals(asks(), asks(onRevealHandled = {}))
    assertNotEquals(asks(), asks(onFileMoved = {}))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    assertNotEquals(asks(onGoToFolder = {}), asks(onGoToFolder = {}))
  }

  /** The four acts one plain-file entry asks the shell, rebuilt from the same references. */
  private fun asks(
    onGoToFolder: (String) -> Unit = this.onGoToFolder,
    onRevealHandled: () -> Unit = this.onRevealHandled,
    onFileMoved: (String) -> Unit = this.onFileMoved,
  ) = FileEditorScreenAsks(
    onBack = onBack,
    onGoToFolder = onGoToFolder,
    onRevealHandled = onRevealHandled,
    onFileMoved = onFileMoved,
  )

  private val onBack: () -> Unit = {}
  private val onGoToFolder: (String) -> Unit = {}
  private val onRevealHandled: () -> Unit = {}
  private val onFileMoved: (String) -> Unit = {}
}
