package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.port.LanguageSignature
import com.jupydroid.app.domain.port.LanguageSignatureHelp
import com.jupydroid.app.syntax.IPythonSyntax
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The focus gate on [rememberCellSignatureHelp]: a cell whose field has lost focus must not ask,
 * and the same harness with focus must - `CellCompletionsGateTest`'s pair, for the sibling
 * pipeline, so the negative case cannot pass because nothing in the harness ever works.
 *
 * The ask is counted rather than inferred from the state alone: a pipeline that never ran also
 * leaves no hints, and a test that cannot tell those apart proves nothing.
 */
@RunWith(AndroidJUnit4::class)
class CellSignatureHelpGateTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun anUnfocusedCellNeverAsksEvenWhileTextChanges() {
    val state = TextFieldState(CALL)
    var asks = 0
    compose.setContent { harness(state, focused = false) { asks++ } }
    compose.runOnIdle { typeTheTrigger(state) }

    // Past the ask delay, so an ask that was going to leave had left.
    val clock = compose.mainClock
    clock.advanceTimeBy(ASK_GRACE_MILLIS)
    compose.runOnIdle { assertEquals("no ask may leave an unfocused cell", 0, asks) }
  }

  @Test
  fun aFocusedCellAsksOnceATriggerIsTyped() {
    val state = TextFieldState(CALL)
    var asks = 0
    lateinit var help: State<CellSignatureHelp?>
    compose.setContent { help = harness(state, focused = true) { asks++ } }
    compose.runOnIdle { typeTheTrigger(state) }

    compose.waitUntil(timeoutMillis = ASK_TIMEOUT_MILLIS) { help.value != null }

    val answered = help.value ?: error("expected the hints to arrive")
    assertTrue("expected the server to have been asked", asks > 0)
    assertEquals(SignatureHelpQuery("$CALL(", CALL.length + 1), answered.query)
  }

  /** The `(` a keystroke inserts at the caret - the one trigger char that opens every ask. */
  private fun typeTheTrigger(state: TextFieldState) {
    state.edit {
      replace(0, length, "$CALL(")
      placeCursorBeforeCharAt(CALL.length + 1)
    }
  }

  @Composable
  private fun harness(state: TextFieldState, focused: Boolean, onAsk: () -> Unit): State<CellSignatureHelp?> =
    rememberCellSignatureHelp(
      state = state,
      focused = remember { mutableStateOf(focused) },
      highlighter = remember { IPythonSyntax() },
      signatureHelpAt = { _, _ ->
        onAsk()
        HELP
      },
    )

  private companion object {
    /** The call the seeded field holds, so appending `(` is a keystroke making a real ask. */
    const val CALL = "join"

    val HELP = LanguageSignatureHelp(listOf(LanguageSignature("join(path)")))

    const val ASK_GRACE_MILLIS = 600L
    const val ASK_TIMEOUT_MILLIS = 2_000L
  }
}
