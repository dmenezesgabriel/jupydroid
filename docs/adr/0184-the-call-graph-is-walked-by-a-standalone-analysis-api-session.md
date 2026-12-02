# ADR-0184 — The call graph is walked by a standalone Analysis API session, and every unresolved edge is recorded

Status: accepted
Date: 2026-11-30

## Context

`AUD-016` measures our runtime call graph: every entry point traced deterministically to its
leaves, so cost can be read off the paths and shared mutable state surveyed against them. A walk is
only deterministic if its edges are *resolved*: `scripts/read_port_surface.py` records the wall a
name match hits — *"a name reached through a variable (`gateway.execute(...)`) cannot be resolved to
its declaration without a Kotlin front end"* — and `AUD-015` already chose a real Kotlin front end
over a second parser for the same reason.

Two mechanisms were available, both on artifacts already in the build:

- **A `@RequiresAnalysisApi` detekt rule.** detekt 2.x supplies the session and the module's
  classpath to such a rule, and `.pre-commit-config.yaml` already documents that the per-compilation
  detekt tasks run them while the aggregate and `*SourceSet` tasks drop them in light mode.
- **A standalone Analysis API program.** detekt's own repackaged AA distribution
  (`dev.detekt:detekt-kotlin-analysis-api`, `…-standalone`) plus `kotlin-compiler` — already on the
  detekt classpath and in the Gradle cache — boots a `StandaloneAnalysisAPISessionBuilder` over any
  set of source roots.

Measured on the tree this session: the standalone route builds a session over the fixture sources
and resolves `middle()` to its declaration (a unit test reads the resolved symbol's own PSI, so a
name match would fail it); over the app's main sources it produces **716** entry points (47 platform
callbacks, 32 UI events, 263 runtime bodies, 374 recompositions) and a walk from
`MainActivity.onCreate` of **1,796** edges, **370** leaves and **2,716** opaque edges. The detekt
rule route has a different cost: the per-compilation tasks are the commit gate, so a walker rule
there runs on every commit, and `detekt-test` at `2.0.0-alpha.5` cannot unit-test an AA rule at all —
it requires a `detekt-api-test-fixtures` capability upstream never publishes
(`gradle/libs.versions.toml`).

The standalone session sees only the library modules it is given. With the Kotlin standard library
alone, calls into Android, Compose and kotlinx are unresolved — which is exactly the case a
measurement must not hide.

## Decision drivers

- A measurement, not a gate: the walker must be runnable on demand and cheap to change, like every
  `scripts/read_*.py` (ADR-0067's produced-counts discipline).
- Testability first: the mechanism must be provable in a plain JVM test with fixtures, not only by
  a full detekt run.
- The entry-point definition and the edges must come from one front end, so the census and the walk
  cannot drift.
- An unresolved edge is evidence, not noise: dropping it would report a smaller graph as complete.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `@RequiresAnalysisApi` detekt rule | detekt supplies session and classpath | Runs inside the commit gate; not unit-testable at alpha.5; a rule that writes a graph is not a rule |
| Standalone AA program in a plain-JVM module | On-demand task; plain JUnit fixtures; one front end for census and walk | Library classpath must be supplied explicitly; unresolved calls are opaque |
| tree-sitter walk | Cheap | A grammar older than the Kotlin 2.4 syntax; parse errors shrink a measurement silently (AUD-015's reason) |

## Decision

The walker is a **standalone Analysis API program in the `:call-graph` plain-JVM module**, run as
`scripts/gradlew-jbr :call-graph:walk --args "<entry point>"`. It is a measurement, never a commit
gate. The census (`EntryPointCensus`) and the walk (`CallGraphWalk`) share one `CallGraphSession`,
so what counts as an entry point and what an edge is are defined by the same front end.

Every call the session cannot resolve is recorded as an **opaque edge** with its call site; the
measurement states what it could not resolve rather than reporting a smaller graph. The session's
application environment is one per JVM and is never disposed, because disposing it poisons the next
session in the same process (measured: `IncorrectOperationException` on the second build).

## Consequences

- No new dependency family: the module consumes detekt's own AA distribution and `kotlin-compiler`,
  already resolved for the build; it carries its own `gradle.lockfile`.
- With the standard library as the only library module, Android/Compose/kotlinx calls are opaque
  leaves. Feeding the app's compile classpath to reduce that is a later decision, made on the walk's
  own output.
- A resolved predicate that should *gate* a commit still has the `@RequiresAnalysisApi` route; this
  ADR decides where the measurement lives, not that resolution is unavailable to gates.
