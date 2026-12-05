package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextRange
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.port.CompletionMatch
import com.jupydroid.app.domain.port.CompletionResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `enabled = false` has to stop [rememberCellCompletions] from ever
 * offering a completion, not merely compile - and the positive case beside it proves the same
 * harness *would* offer one, so the negative case cannot pass by accident
 * - an assertion that cannot fail is a defect the reader cannot see in a green log.
 *
 * The third case pins the other gate in the same pipeline: an answer with no matches closes the
 * list it opened, rather than leaving an emptier popup behind.
 */
@RunWith(AndroidJUnit4::class)
class CellCompletionsGateTest {
  @get:Rule val compose = createComposeRule()

  /** How many times the kernel was asked, so "never asked" is distinguishable from "asked, empty". */
  private var asks = 0

  @Test
  fun disabledNeverOffersCompletionsEvenWhenTheKernelWould() {
    val state = fieldWith(QUERY)
    lateinit var completions: State<CellCompletions?>
    compose.setContent { completions = harness(state, enabled = false, answersFor = ANSWERS) }

    // Long enough that an answer would have arrived if one were coming: the pipeline debounces
    // by 250ms, so an immediate check here would pass whether or not the gate did anything.
    compose.mainClock.advanceTimeBy(SETTLE_GRACE_MS)
    compose.runOnIdle { assertNull(completions.value) }
  }

  @Test
  fun enabledOffersWhatTheKernelAnswers() {
    val state = fieldWith(QUERY)
    lateinit var completions: State<CellCompletions?>
    compose.setContent { completions = harness(state, answersFor = ANSWERS) }

    compose.waitUntil(timeoutMillis = REPORT_TIMEOUT_MS) { completions.value != null }
    assertEquals(MATCHES, completions.value?.result?.matches)
  }

  /**
   * A second answer that finds nothing takes the list away. Asked of the same harness that just
   * drew one, so the window is open when the empty answer arrives - a case that started from
   * nothing would pass on the pipeline's own `completions.value = null` and prove nothing.
   */
  @Test
  fun anAnswerWithNoMatchesClosesTheListItOpened() {
    val state = fieldWith(QUERY)
    lateinit var completions: State<CellCompletions?>
    compose.setContent { completions = harness(state, answersFor = ANSWERS) }
    compose.waitUntil(timeoutMillis = REPORT_TIMEOUT_MS) { completions.value != null }

    compose.runOnIdle { typeInto(state, NO_MATCH_QUERY) }
    compose.waitUntil(timeoutMillis = REPORT_TIMEOUT_MS) { asks == 2 }
    compose.waitForIdle()

    compose.runOnIdle { assertNull(completions.value) }
  }

  private fun typeInto(state: TextFieldState, text: String) {
    state.edit {
      replace(0, length, text)
      placeCursorBeforeCharAt(text.length)
    }
  }

  private fun fieldWith(text: String): TextFieldState = TextFieldState(text, TextRange(text.length))

  @Composable
  private fun harness(
    state: TextFieldState,
    enabled: Boolean = true,
    answersFor: Map<String, CompletionResult>,
  ): State<CellCompletions?> = rememberCellCompletions(
    state = state,
    focused = remember { mutableStateOf(true) },
    completionsAt = { code, _ ->
      asks++
      answersFor.getValue(code)
    },
    enabled = enabled,
  )

  private companion object {
    const val QUERY = "pri"

    /** The same two letters, in front of a word the kernel knows nothing about. */
    const val NO_MATCH_QUERY = "print"

    val MATCHES = listOf(CompletionMatch("print", "print"))
    val ANSWERS = mapOf(QUERY to CompletionResult(MATCHES, 0, QUERY.length), NO_MATCH_QUERY to CompletionResult.NONE)
    const val SETTLE_GRACE_MS = 600L
    const val REPORT_TIMEOUT_MS = 2_000L
  }
}
