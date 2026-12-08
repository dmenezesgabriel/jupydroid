package com.jupydroid.app.property

import org.jetbrains.jetCheck.ImperativeCommand

/**
 * The scenario half of a seeded property run, in one home (ADR-0211, ADR-0213).
 *
 * [PropertyRuns] pins an invariant of **one call**; this pins an invariant of a **run of calls**,
 * which is the shape a stop racing a start, a counter that has to come back down or a registry that
 * binds one name has. jetCheck's `checkScenarios` generates the calls themselves, shrinks the
 * sequence that failed to a shorter one that still fails, and prints the seed that replays it - the
 * same seed knob a value property uses, through [PropertyRuns.parameters].
 *
 * The object a scenario drives is built **inside** the supplier, once per iteration: shrinking
 * replays the same calls against a freshly built one, so a world shared between iterations would
 * carry the state that made the failure happen and hide the call that causes it.
 *
 * ```
 * StatefulRuns.scenarios {
 *   val world = MyWorld()
 *   ImperativeCommand { environment -> environment.executeCommands(world.commands()) }
 * }
 * ```
 */
internal object StatefulRuns {
  /** Runs [scenario] with [PropertyRuns]' budget, shrinking the command sequence that fails. */
  fun scenarios(scenario: () -> ImperativeCommand) {
    PropertyRuns.parameters().checkScenarios { scenario() }
  }
}
