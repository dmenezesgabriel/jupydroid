package com.jupydroid.app.ui.editor

import org.junit.Assert.fail
import kotlin.coroutines.cancellation.CancellationException

/**
 * Asserts that the language-server ask [block] makes reaches its caller as a [CancellationException].
 *
 * JUnit's `assertThrows` takes a plain `ThrowingRunnable`, so an ask that suspends needs
 * `runBlocking` around it — two lambdas under the test's own, which is a level deeper than the
 * rule allows. The ask is genuinely superseded here, so what this pins is that a cancelled ask is
 * rethrown rather than swallowed.
 *
 * ```
 * assertCancelsTheAsk { completion.at(cells("cell-1"), "cell-1", "pri", 3) }
 * ```
 */
internal suspend fun assertCancelsTheAsk(block: suspend () -> Unit) {
  try {
    block()
  } catch (expected: CancellationException) {
    return
  }
  fail("expected the ask to be cancelled, but it answered")
}
