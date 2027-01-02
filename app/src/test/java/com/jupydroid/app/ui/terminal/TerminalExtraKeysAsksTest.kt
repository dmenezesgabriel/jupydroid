package com.jupydroid.app.ui.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the extra-keys row asks its caller is one value, and each act it carries reaches the caller's
 * own function (ADR-0246). [TerminalPaneScreen] builds it once per view model, so the row's own
 * recomposition skips while nothing it reads has changed.
 *
 * ```
 * TerminalExtraKeysAsks(
 *   onTapModifier = viewModel::tapModifier,
 *   onLongPressModifier = viewModel::longPressModifier,
 *   onKey = viewModel::type,
 *   onTypeText = { text -> inputState.edit { typeTextAtCaret(text) } },
 * )
 * ```
 */
class TerminalExtraKeysAsksTest {
  private val onTapModifier: (TerminalModifierKey) -> Unit = {}
  private val onLongPressModifier: (TerminalModifierKey) -> Unit = {}
  private val onKey: (String) -> Unit = {}
  private val onTypeText: (String) -> Unit = {}

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, onKey, onTypeText)
    val second = TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, onKey, onTypeText)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  @Test
  fun everyActIsInTheValue() {
    val base = TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, onKey, onTypeText)

    assertNotEquals(base, TerminalExtraKeysAsks({}, onLongPressModifier, onKey, onTypeText))
    assertNotEquals(base, TerminalExtraKeysAsks(onTapModifier, {}, onKey, onTypeText))
    assertNotEquals(base, TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, { _: String -> }, onTypeText))
    assertNotEquals(base, TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, onKey, { _: String -> }))
  }

  /** The value is a carrier, not a filter: a key the row sends reaches the caller's function unchanged. */
  @Test
  fun aSentKeyReachesTheCallersFunction() {
    val sent = mutableListOf<String>()
    val asks = TerminalExtraKeysAsks(onTapModifier, onLongPressModifier, onKey = { sent += it }, onTypeText)

    asks.onKey("\u001B[A")

    assertEquals(listOf("\u001B[A"), sent)
  }
}
