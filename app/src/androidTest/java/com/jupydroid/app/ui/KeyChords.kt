package com.jupydroid.app.ui

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.KeyInjectionScope
import androidx.compose.ui.test.withKeyDown

/**
 * Presses once with every key in [keys] held down, outermost first, then releases them in reverse.
 *
 * A chord is the composition of the modifiers it holds, and spelling it as nested `withKeyDown`
 * blocks nests a level per modifier - which is a `NestedControlFlowDepth` finding, and the reason
 * the pair lives here rather than at each call site.
 *
 * ```
 * performKeyInput { withKeysDown(listOf(Key.CtrlLeft, Key.ShiftLeft)) { pressKey(Key.S) } }
 * ```
 */
@OptIn(ExperimentalTestApi::class) // `withKeyDown`'s own opt-in requirement
internal fun KeyInjectionScope.withKeysDown(keys: List<Key>, press: () -> Unit) {
  if (keys.isEmpty()) return press()
  withKeyDown(keys.first()) { withKeysDown(keys.drop(1), press) }
}
