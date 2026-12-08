package com.jupydroid.app.property

import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.PropertyChecker
import java.util.function.Predicate

/**
 * How a property run is bounded and how a failure is replayed, in one home (ADR-0211).
 *
 * The run takes the engine's own seed, so every gate explores inputs no earlier run did; what a
 * failure prints is the seed that produced it, and [SEED_PROPERTY] is the argument that replays
 * exactly that run. A seed is never committed as the default: jetCheck deprecates pinning one on
 * purpose, because a test edit or an engine change makes the pinned argument meaningless, and the
 * permanent record of a counterexample is the example test beside the property.
 *
 * ```
 * PropertyRuns.forAll(Generator.integers(0, 9)) { digit -> assertTrue(digit in 0..9) }
 * // a failure prints withSeed(12345); re-run with -Djupydroid.property.seed=12345
 * ```
 */
internal object PropertyRuns {
  /**
   * Runs per property.
   *
   * A budget, not a target: the whole unit task is a gate that runs on every commit, and a property
   * that needs more than this to fail is one whose generator is not aimed at the class yet.
   */
  const val ITERATIONS = 200

  /** The knob a repeated failure is run with; named once so a journal entry and a command agree. */
  const val SEED_PROPERTY = "jupydroid.property.seed"

  /**
   * Runs [check] over values drawn from [generator], shrinking the first value that throws to a
   * smaller one that still throws.
   *
   * [check] reports a broken invariant by throwing, which is what JUnit's assertions do; the run's
   * own exception is jetCheck's, and its message carries the seed to repeat it with.
   */
  fun <A> forAll(generator: Generator<A>, check: (A) -> Unit) {
    val property = Predicate<A> { value ->
      check(value)
      true
    }
    parameters().forAll(generator, property)
  }

  /**
   * The run policy both shapes share: [ITERATIONS], and [SEED_PROPERTY]'s value when it is set.
   *
   * [forAll] and [StatefulRuns] take it from here, so a value property and a scenario cannot
   * disagree about the budget or about what a printed seed replays.
   */
  fun parameters(): PropertyChecker.Parameters {
    val bounded = PropertyChecker.customized().withIterationCount(ITERATIONS)
    return replaying(bounded)
  }

  /**
   * [parameters] re-seeded from [SEED_PROPERTY] when it is set, unchanged otherwise.
   *
   * `withSeed` is deprecated to catch exactly this case's opposite: replaying a printed failure is
   * what it is for, and committing the argument to version control is what it warns against.
   */
  @Suppress("DEPRECATION")
  private fun replaying(parameters: PropertyChecker.Parameters): PropertyChecker.Parameters {
    val configured = System.getProperty(SEED_PROPERTY) ?: return parameters
    return parameters.withSeed(configured.toLong())
  }
}
