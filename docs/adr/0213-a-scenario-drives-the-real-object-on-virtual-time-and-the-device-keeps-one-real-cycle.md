# ADR-0213 — A scenario drives the real object on virtual time, and the device keeps one real cycle

Status: accepted
Date: 2026-12-08

## Context

[ADR-0211](0211-a-seeded-property-pins-the-class-of-input-and-its-seed-replays-it.md) chose jetCheck and
its `checkScenarios`, which generates and shrinks a **sequence** of commands, and left two questions
open for the families that are state machines.

The first is mechanical. The three subjects of OPS-026's server-lifecycle family measure time and
start coroutines: `IdleServerStopper` waits out thirty seconds of continuous idleness,
`ActiveCellRuns` counts live runs, and `SpaceSpawnSockets` binds one name per running Space. jetCheck
runs its commands **synchronously on the calling thread**, and `runTest` is a blocking runner of its
own, so the obvious composition - `runTest` per iteration - nests one blocking runner inside another.
The reference has no answer to copy: `intellij-community`'s `checkScenarios` drives a synchronous
model (`platform/testFramework/src/com/intellij/testFramework/propertyBased/ActionOnFile.java`), not a
coroutine scheduler.

The second is where a class's mechanism can be proved at all. A spawn socket's defect - a close that
returns before its accept loop ends, so the name stays held - lives in `android.net.LocalServerSocket`,
which is stubbed off-device, so a JVM property cannot carry it.

## Decision

**1. A scenario drives the real object on a test scheduler it owns, and the commands carry their own
inputs.**

- Each iteration builds its world inside jetCheck's supplier - a `TestCoroutineScheduler`, a
  `StandardTestDispatcher`, a `CoroutineScope` on it - and cancels it when the sequence ends. A world
  shared between iterations would carry the state that made the failure happen and hide the command
  that causes it.
- The commands' inputs travel as **the command value**: `Generator.zipWith(event, drawnValue)` and
  `.map { ImperativeCommand { … } }`. `Environment.generateValue` inside a command produced by
  `executeCommands` fails generation on some seeds with `CannotSatisfyCondition: cannot generate
  enough sufficiently different values` - measured on the runs suite before it was changed, so the
  shape is forbidden rather than merely unfashionable.
- **An instant is generated in both orders.** `advanceTimeBy` runs what is due strictly before the
  arrival instant and leaves a task due exactly then to the next step, so a step at that instant runs
  it. One event moves time, the next changes state, and a third (`SETTLE`) runs what is pending with
  nothing interleaved: a run starting as the grace fires and the grace firing with nothing running are
  both inputs, which is the member `GAP-238` was.
- **The generator is aimed at the class.** A uniform advance lands on a deadline with probability
  ~0, and 200 iterations of it found nothing; `ADVANCE_TO_THE_GRACE` advances exactly to the instant
  the grace ends, and the property fails on the first hand of the mutation. ADR-0211's "a property
  that needs more iterations is one whose generator is not aimed" is the rule this obeys.
- **The oracle is a simpler model of the rule, never a copy of the loop.** The idle world knows one
  thing - when the current stretch of idleness began - and what follows from it; the stopper waits on
  flows and restarts timeouts. Both are compared on what a caller can observe: the virtual instant
  `stopServer` was called at, `inFlight`'s value, the opener's record of what it was asked for.

**2. A class whose mechanism exists only on the device keeps one real cycle there, and the generated
sequence on the JVM.**

The JVM property covers the contract (`SpaceSpawnSockets.sync` opens what is running, closes what is
not, closes before it opens, and never throws) with an opener that answers as the platform can -
opens, refuses, explodes, or will not close. The mechanism itself is one bounded real cycle in
`SpawnSocketBindingDeviceTest`, which has existed since `GAP-233` and re-binds a parked socket twenty
times.

**A device test that cannot fail under the defect it names is not shipped.** Driving
`SpaceSpawnSockets.sync` through real names was written for this family and then removed: with
`close()` mutated to stop joining its accept loop, the sequence still passed, because the same name is
re-bound a dispatch later and the parked accept has ended by then - while the rebind test failed at
round 0 with `round 0: a rebind after close threw null`. Coverage that survives its own defect is a
comment with a green tick.

## Consequences

- **What it forbids.** A world shared across iterations; `runTest` inside a property; a nested
  `Environment.generateValue`; a uniform-value generator expected to stumble onto an instant; a device
  sequence test kept for company.
- **What it costs.** 200 iterations per property. Measured on this tree: the six property suites are
  16 tests and 1.1 s summed on a quiet host (2.1 s under the gate's own load) - the idle stop 0.5 s,
  the runtime clear 0.4-1.1 s, the registry 0.05 s, the counter 0.15 s, plus ADR-0211's two - inside a
  `:app:testDebugUnitTest` whose 4596 tests summed to 34.48 s with the host to itself.
- **What a future reader will be tempted to "fix".** `ADVANCE_TO_THE_GRACE` and `SETTLE` look like the
  test knowing the answer. They are the aimed generator and the both-orders protocol; replacing them
  with a uniform advance makes the suite green against the defect it exists for, which is what the
  first draft did until the mutation said so.
