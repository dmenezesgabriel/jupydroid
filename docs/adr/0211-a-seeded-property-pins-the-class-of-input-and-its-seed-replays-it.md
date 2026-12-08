# ADR-0211 — A seeded property pins the class of input, and the seed it prints replays it

Status: accepted
Date: 2026-12-07

## Context

A `fix` commit here leaves a regression test built from the report's own example. That is the right
test, and it is not the whole guarantee: 456 `fix` commits later, the same families keep producing
the same shaped defects — a path that climbs out, a comment read as code, a stop that races a start,
a history walk that interrupts itself, a metadata field that is not a string. Each of those was a
*class* of input, and each was repaired against one member of it.

The reference that has solved this is the one built by JetBrains for the JVM:
`intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` runs generated command sequences over
the real model (`platform/testFramework/src/com/intellij/testFramework/propertyBased/MadTestingUtil.java`,
`ActionOnFile.java`) and functional properties through jqwik
(`jps/jps-builders/testSrc/org/jetbrains/jps/incremental/storage/SourceToOutputMappingFuzzTest.kt`).
Nothing else in the reference set has the method: `termux-app`'s two fuzz tests drive `new Random()`
with no seed (`terminal-emulator/src/test/java/com/termux/terminal/TerminalRowTest.java`), and
jupyterlab, vscode and vscode-jupyter have no property library at all. The shipped
`jupyter-server==2.21.1` carries pytest, `flaky` and `pytest-jupyter` in its `test` extra, no
hypothesis.

Two constraints bound the JVM choice. The unit-test task runs **JUnit 4**, 4580 tests on it, and
moving that task to the JUnit Platform is a delivery change of its own. And a failure must print
what a person needs to repeat it: this host is shared and a failure in CI's log is the only copy of
it — which is the correction `TerminalRowTest` had to make after transcribing termux's unseeded
`new Random()`. What it prints is a seed to replay, not a seed frozen in the source.

## Decision drivers

1. A failure must replay from what its own message prints, without a re-run.
2. A failure must shrink to a small input, or a 300-step action sequence is unreadable.
3. The model-based half — a sequence of operations over a real object — must be supported, because
   half the families are state machines.
4. The test classpath must not grow a second Kotlin runtime, a reflection jar or a coroutines pin
   for a test-only engine.
5. The existing 4580 JUnit 4 tests must keep running unchanged.

## Options considered

| Option | Pro | Con |
|---|---|---|
| jqwik (`intellij`'s functional properties) | the reference's own engine; `@Property` is pleasant | needs the JUnit Platform and the vintage engine for all 4580 tests |
| kotest-property 5.9.1 | maintained; `PropTestConfig(seed = …)`; shrinks values | pulls `kotlin-reflect` 1.9.23, `rgxgen`, `java-diff-utils` and a coroutines pin onto a compiler-2.4 test classpath; no command-sequence shrinker |
| jetCheck 0.3.0 (`intellij`'s model-based engine) | 86 KB; one compile dependency (`org.jetbrains:annotations`); prints `withSeed(n)`/`recheckingIteration(n)`; `checkScenarios` shrinks a command sequence; plain JUnit 4 | an imperative, Java-shaped API; 0.3.0 is a young release |
| hand-rolled `Random` with a fixed seed | no dependency at all; the shape `TerminalRowTest` already has | no shrinking of values or sequences; every suite re-invents its generators |

## Decision

**The JVM suite uses jetCheck 0.3.0, and the Python suite uses hypothesis.** Every run takes the
engine's own seed, and the seed a failure prints is the argument that replays that run
(`-Djupydroid.property.seed` / `JUPYDROID_PROPERTY_SEED`). No seed is committed as a default.

jetCheck wins over jqwik on constraint 5 and over kotest on constraint 4, and it alone satisfies
constraint 3 without a hand-written shrinker. The Java-shaped API is the price: a Kotlin suite calls
`PropertyChecker.customized().withIterationCount(…)` through
`app/src/test/java/com/jupydroid/app/property/PropertyRuns.kt`, which is the one home for the
iteration count and the replay knob.

**The seed is not frozen, and that is deliberate.** jetCheck deprecates `withSeed` on purpose —
"fine to call during test debugging, but it should not be committed to version control and used in
regression tests, because any changes in the test itself or the framework can render the passed
argument obsolete" — and hypothesis's `derandomize` has the same cost. A fresh seed is what makes a
suite find input no earlier run did; the printed seed is what makes the finding repeatable; and the
permanent record of a counterexample is the example test that lands with its fix, which this
repository already writes for every repair.

hypothesis is the ecosystem's own mechanism for a language whose reference set offers none:
`@given` for a functional property and `RuleBasedStateMachine` for a sequence, with the smallest
falsifying example printed.

## Consequences

- **What it forbids.** A property may not assert on private state — only on what a caller, a file on
  disk or a refusal can observe (a returned `java.io.File`, a thrown refusal naming the path, a
  name, a row of text). It may not assert an iteration's wall-clock time: the count is fixed (200)
  and the suite's cost is measured, because a wall clock on a shared host measures the neighbours.
  It may not pin its seed as the default, and a suite whose only evidence is one seed's run has not
  been designed — the seed arrives to replay a failure, never to make the suite repeat.
- **What it costs.** Every suite prints its seed only when it fails — jetCheck's message carries
  `withSeed(n)`, and a re-run with that value must reproduce the same counterexample. A suite whose
  failure needs the seed *and* a hand-edited input has a generator too loose.
- **What it means for the gate.** A fresh seed per run can surface a new counterexample in a commit
  that did not touch the code — that is the item's value, and the log names the seed to replay it.
  The fix then lands red first, and the example test beside the property becomes the permanent pin.
- **What a future reader will be tempted to "fix".** The iteration count looks low next to a fuzz
  run's; it is a budget the whole unit task pays (measured 59 s wall, 4580 tests) and a property
  that needs more iterations is a property whose generator is not targeted enough.
- **The functional-versus-stateful split is not a hierarchy.** A functional property asserts an
  invariant of one call (`ArchiveContainment.destinationFor` never leaves the root); a scenario
  asserts an invariant of a run of calls (`IdleServerStopper` stops only after a grace of continuous
  idleness). Both are in the same suite and the same task.
