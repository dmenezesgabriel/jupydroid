package com.jupydroid.app.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `withKeysDown` holds every key it is given while the press it wraps arrives, which is what a
 * chord such as `Ctrl Shift S` is and what two nested `withKeyDown` blocks spelled by hand.
 *
 * Instrumented because only a focused node in a real composition reports the modifiers the
 * framework attaches to the event it receives - that dispatch is the fixture's whole promise.
 */
@OptIn(ExperimentalTestApi::class) // `performKeyInput`'s own opt-in requirement
@RunWith(AndroidJUnit4::class)
class KeyChordsTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun everyKeyIsHeldWhileThePressArrives() {
    val received = mutableListOf<KeyEvent>()
    compose.setContent { KeyRecorder { received += it } }
    val recorder = compose.onNodeWithTag(RECORDER)
    recorder.requestFocus()
    recorder.assertIsFocused()

    recorder.performKeyInput {
      withKeysDown(listOf(Key.CtrlLeft, Key.ShiftLeft)) { pressKey(Key.S) }
    }

    val press = requireNotNull(received.singleOrNull { it.key == Key.S }) {
      "the press of S never reached the node: $received"
    }
    assertTrue("ctrl is not held on $press", press.isCtrlPressed)
    assertTrue("shift is not held on $press", press.isShiftPressed)
  }

  @Test
  fun anEmptyChordPressesWithNothingHeld() {
    var received: KeyEvent? = null
    compose.setContent { KeyRecorder { received = it } }
    val recorder = compose.onNodeWithTag(RECORDER)
    recorder.requestFocus()
    recorder.assertIsFocused()

    recorder.performKeyInput {
      withKeysDown(emptyList()) { pressKey(Key.A) }
    }

    val press = requireNotNull(received) { "the recorded node received no key event at all" }
    assertEquals(Key.A, press.key)
    assertFalse("ctrl is held on $press with no chord", press.isCtrlPressed)
    assertFalse("shift is held on $press with no chord", press.isShiftPressed)
  }

  /** A focusable node that reports every key-down event it is handed. */
  @Composable
  private fun KeyRecorder(onKeyDown: (KeyEvent) -> Unit) {
    Box(
      Modifier
        .size(NODE_SIZE)
        .testTag(RECORDER)
        .onPreviewKeyEvent { event ->
          if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
          onKeyDown(event)
          true
        }
        .focusable(),
    )
  }

  private companion object {
    const val RECORDER = "key-recorder"

    /** A placed node of some size: an unplaced one is never granted focus, so it hears nothing. */
    val NODE_SIZE = 48.dp
  }
}
