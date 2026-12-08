# OPS-026 — A fix is pinned by the class of input that broke it, not only by its example

Milestone: `M13.5` · State: in-progress · Depends on: — · Closes: —

> An `OPS-NNN` item ships no app capability: it changes the repository and closes on the command
> that reproduces it ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)).
> **Delete this file when the item ships**; its durable residue is
> [ADR-0211](../adr/0211-a-seeded-property-pins-the-class-of-input-and-its-seed-replays-it.md),
> [ADR-0212](../adr/0212-pythons-prose-is-what-its-own-tokenizer-names.md),
> [ADR-0213](../adr/0213-a-scenario-drives-the-real-object-on-virtual-time-and-the-device-keeps-one-real-cycle.md) and
> the code comments ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A repair in one of the seven families below is pinned by a property over the **class** of input that
broke it, not only by the example the report carried: the suite fails for any input in the class,
shrinks to a small one, and prints the seed that replays it on demand.

### Completeness & UX states

Not user-facing — an `OPS-NNN` ships no screen, so there is no loading/empty/error state to define,
no layout to measure and no Maestro flow. What stands in for the device is the command that
reproduces each suite and the seed-replay transcript in the commit body.

## Demo

Not a device demo: nothing on screen changes. Each task closes on these, recorded in its commit
body — run on the host, through `devjob`:

1. **The suite, green, inside its budget**: `devjob ./gradlew :app:testDebugUnitTest --tests
   '*PropertyTest'` — with the wall and CPU time measured, and the whole task's time taken with
   `--rerun` before and after the task.
2. **A failure in the class, from a mutated line**: the mutation named per task, the run that fails,
   and **the seed the failure prints**.
3. **The replay of that seed**: `-Djupydroid.property.seed=<the printed seed>` re-runs the same
   shrunk counterexample; the transcript names the same input.
4. For the Python half: `uv run --locked python -m unittest scripts.<module>_test` with
   `JUPYDROID_PROPERTY_SEED=<the printed seed>`.

The evidence is local and never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)); the commit body
quotes the lines it relies on.

## Who else implements this

Verified by reading the pinned clones under `reference/research_repos/` and the metadata of the
package the image ships, today.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690` | ABSENT | `jupyterlab/package.json` | jest and `@jupyterlab/testing`; no property library, no `fast-check` or `jsverify` |
| `vscode@3f3380c` | ABSENT | `vscode/package.json` | mocha + playwright; no property library |
| `vscode-jupyter@f01d80c` | ABSENT | `vscode-jupyter/package.json` | mocha; no property library |
| `intellij-community@406a27a` | **FULL** | `platform/testFramework/src/com/intellij/testFramework/propertyBased/` (jetCheck 0.2.2, `org.jetbrains:jetCheck`, `-Dseed=` replay), `jps/jps-builders/testSrc/org/jetbrains/jps/incremental/storage/SourceToOutputMappingFuzzTest.kt` (jqwik) | generated command sequences over the real model (`ImperativeCommand`, `checkScenarios`), shrunk and replayed by seed |
| `termux-app@3df69d1` | PARTIAL | `terminal-emulator/src/test/java/com/termux/terminal/TerminalRowTest.java`, `…/OperatingSystemControlTest.java` | JUnit 4 with an **unseeded** `new Random()`, so a failure is not reproducible |
| `winlator@fb66541` | ABSENT | `app/build.gradle` | no test source set and no test dependency |
| the shipped rootfs (`jupyter-server==2.21.1`) | ABSENT | PyPI metadata of 2.21.1, `test` extra | pytest, `flaky`, `pytest-jupyter`; no hypothesis |

**Count:** 1 of 7 has the method, 1 has a seedless imitation of it, 5 have none. The JVM half has an
authoritative model to follow — `intellij-community`'s own `propertyBased` framework — and the Python
half has no reference to imitate, which is why it takes Python's own mechanism instead.

## Implementation inventory

### intellij-community@406a27a

| Concern | Files |
|---|---|
| Driver | `platform/testFramework/src/com/intellij/testFramework/propertyBased/MadTestingUtil.java` (`PropertyChecker.customized().withIterationCount(1).checkScenarios(() -> action)`) |
| One command | `…/propertyBased/ActionOnFile.java` (`Environment.generateValue`, `Environment.logMessage`), `…/DeleteRange.java` |
| Nested sequences | `org.jetbrains.jetCheck.ImperativeCommand.Environment.executeCommands`, reached from a command's `performCommand` |
| Generators | `org.jetbrains.jetCheck.Generator` (`integers`, `listsOf`, `sampledFrom`, `frequency`, `zipWith`, `recursive`), `IntDistribution` |
| Seed and replay | `PropertyChecker.Parameters.withSeed` / `withIterationCount` / `recheckingIteration`; `KotlinCodeInsightSanityTest` reads `System.getProperty("seed")` |
| Arbitrary from a real model | `jps/jps-builders/testSrc/org/jetbrains/jps/incremental/storage/SourceToOutputMappingFuzzTest.kt` |

The disagreement worth naming: `intellij-community` runs **both** jqwik (JUnit Platform, `@Property`)
and jetCheck (plain JUnit 4, imperative). They are not alternatives there — one is a functional
property, the other a generated command sequence — and our suite needs both shapes too, from one
runner.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| The JVM engine | `intellij` → jqwik on the JUnit Platform; `intellij` → jetCheck on plain JUnit 4; Maven Central → kotest-property; nothing → hand-rolled `Random` | jqwik needs the whole unit-test task moved to the JUnit Platform with the vintage engine; kotest carries `kotlin-reflect`, `rgxgen`, `java-diff-utils` and a coroutines pin; hand-rolled has no shrinking and no sequence shrinking | **jetCheck 0.3.0**: 86 KB, its only compile dependency is the annotations jar, it prints `withSeed(n)`/`recheckingIteration(n)` on failure, and `checkScenarios` shrinks a command sequence — on the JUnit 4 runner, unchanged |
| The Python engine | `jupyter-server` → pytest only; Python's ecosystem → hypothesis | hypothesis carries a GIL-free test of its own semantics and needs `settings(deadline=None)` for filesystem suites | **hypothesis**: `@given(seed=…)`, `RuleBasedStateMachine`, smallest falsifying example printed; no reference to imitate, so the ecosystem's standard one |
| Where the seed lives | each suite its own constant; one knob for the tree; no knob at all | a per-suite constant is invisible when a run must be repeated from CI's log; jetCheck deprecates a committed seed because a test edit makes it rot | **one replay knob**, `-Djupydroid.property.seed` / `JUPYDROID_PROPERTY_SEED`, set only to repeat a failure; every ordinary run takes the engine's own seed |
| The budget | wall clock asserted in the test; iterations fixed and the time measured | a wall-clock assertion measures the neighbours on a shared host (AGENTS.md) | **iterations fixed per property (200)**, the suite's wall and CPU time measured and reported in the commit, never asserted |
| What a property may assert | private state; the public surface | private state pins the implementation (test-behavior) | **the public surface only** — a returned `File`, a refusal, a name, a rendered row |

Anything here that outlives the item becomes an ADR before this file is deleted.

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Property engine, JVM | absent | `intellij-community@406a27a platform/testFramework/src/com/intellij/testFramework/propertyBased/MadTestingUtil.java` | absent |
| Property engine, Python | absent | none — `jupyter-server==2.21.1`'s `test` extra is pytest only | absent; hypothesis is the ecosystem's |
| Seeded input in one suite | present and partial: `app/src/test/java/com/jupydroid/app/terminal/TerminalRowTest.kt` (`FUZZ_SEED`, transcribed from termux's unseeded `Random`) | `termux-app@3df69d1 terminal-emulator/src/test/java/com/termux/terminal/TerminalRowTest.java` | one suite, one fixed seed, no shrinking, no replay knob |
| A class pinned rather than an example | present per fix only (`ArchiveContainmentTest` does not exist; the coverage is the example-level `TarZstdExtractorTest`) | `intellij`'s generated sequences | every family named below |
| Sequence shrinking | present: `StatefulRuns.scenarios` runs `checkScenarios`, which shrinks the command sequence that failed | `org.jetbrains.jetCheck.Scenario` | — |

The seven families, and the fixes that name them (`git log --pretty=%h%x20%s`):

| Family | The fixes it answers |
|---|---|
| paths and archive entries | `8e94d6bdb`, `dc2d1237b`, `d7dccc777`, `76b1957bb`, `9648b9057`, `4089d1da2` |
| the gate scripts | `529431698`, `1fe61871c`, `690bf7451`, `9835caf44`, `1718e1cec`, `2023f30f6`, `fd58f0f71` |
| server lifecycle and concurrency | `672651a4c`, `6be3d1b9d`, `f5225011b`, `0e67dd171`, `00f7b6ce2`, `31ad55a53`, `793152a86`, `a2dcdf616`, `b68bf1884`, `1110c6d32` |
| cell editing and undo | `194bf808c`, `7c813076a`, `22e128ad1`, `62b879281`, `fcb8876e1`, `62a0a1e59`, `706fe1661`, `eadc05b8a` |
| parsers | `a15425339`, `f632126b5`, `d1c6485ac`, `cafa6c715`, `af51d0c57f` |
| the terminal grid | `7d8630f1e`, `230fcb873`, `9a80a9bec`, plus every reserved-space touch fix |
| tabs and rename | `c8bf16f71`, `7edf3373b`, `83584930a`, `28eb36c2d`, `95eaaf6e3`, `518800b03`, `44f2e11ac` |

## Deviations

- **No JUnit Platform move.** jqwik is `intellij`'s functional-property engine and would be the
  closest imitation, but it needs the whole unit-test task on the platform; that is a delivery
  change with its own risks and belongs to a separate item if it is ever wanted.
- **Python takes hypothesis**, which no reference uses: the shipped `jupyter-server` suite is
  pytest-only. The ecosystem's standard is the native mechanism for a language whose reference
  offers none.
- **No property over a Compose screen.** A drawn surface is asserted by the instrumented and Maestro
  tiers; a seeded property there would generate unassertable pixels.

## Open decisions

- ~~Whether a family's suite may drive a real process (the spawn socket, a server start) or must stay
  on fakes.~~ Settled in T3: a class whose mechanism exists only on the device keeps one bounded real
  cycle there and the generated sequence on the JVM, and a device test that passes under the defect it
  names is not shipped ([ADR-0213](../adr/0213-a-scenario-drives-the-real-object-on-virtual-time-and-the-device-keeps-one-real-cycle.md)).
- Whether hypothesis's `.hypothesis/` example database is kept in CI. **No**, settled by the Python
  half's suite: `database=None`, because the printed seed is the replay and a stored example is keyed
  to the test rather than to the run. hypothesis still caches constant strategies there, and writes its
  own `.gitignore` into that directory.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — (the item changes no production behaviour) |
| `domain/port` | — |
| `data/<mechanism>` | the subjects under test: `data/disk/WorkspaceRoot.kt`, `data/space/ArchiveContainment.kt`, `scripts/kotlin_source.py`, `scripts/script_source.py`, `scripts/xml_source.py`, `data/space/IdleServerStopper.kt`, `ui/editor/CellUndo.kt`, `terminal/GridReflow.kt`, `NotebookBackStack` |
| `data/fake` | — |
| `ui/<screen>` | — |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/property/PropertyRuns.kt`, `…/data/space/ArchiveContainmentPropertyTest.kt`, `…/data/disk/WorkspaceRootPropertyTest.kt`, `…/property/StatefulRuns.kt` (T3), per-family `*PropertyTest.kt` |
| instrumented tests | — |
| `.maestro/` flow + `scripts/` driver | — (nothing on screen changes) |

## Tasks

One TDD unit each, one conventional commit each. The red is mechanical here: the property is written
first and a **mutation of the line it guards** is what makes it fail — an example-level test that
passes against a mutated line is the failure this item exists to prevent.

- [x] **T1 — paths and archive entries**: jetCheck adopted, `PropertyRuns` (one seed knob, one
      iteration count), and properties over `ArchiveContainment.destinationFor`/`sourceFor`/
      `targetFor` and `WorkspaceRoot.fileAt`/`servedAt` — for every generated name, a returned file
      is inside the root by the JDK's own `Path` oracle and a name that climbs out is refused.
- [x] **T2 — the gate scripts**: hypothesis adopted; `kotlin_source.without_comments` keeps length
      and newlines and loses every comment, `script_source` and `xml_source` the same over their
      syntaxes, and a `//` inside a literal is never prose.
- [x] **T3 — server lifecycle and concurrency**: `StatefulRuns` (the command-sequence driver), the
      idle-stop model against virtual time, the in-flight counter never negative, a start's `run/`
      freshness, and one real spawn-socket bind/close cycle.
- [ ] **T4 — cell editing and undo**: a model over `EditorUiState`'s pure transforms and
      `CellUndo` — insert/move/delete/merge/split, undo restores exactly, redo replays.
- [ ] **T5 — parsers**: syntax spans in bounds and ordered, markdown tables and heading numbering,
      HTML fragments, and an nbformat round-trip for a notebook whose fields are not strings.
- [ ] **T6 — the terminal grid**: a char-array model of writes and scrolling, wide/combining/
      surrogate characters, and a reflow that keeps the text and puts the cursor in bounds.
- [ ] **T7 — tabs and rename**: the back stack against `openDocumentPaths`, a close that activates
      its neighbour, and a rename that moves every occurrence and no other.
- [ ] **T8 — the remaining gate scripts**: citation extraction, the backlog's one marker, evidence
      citations, and the hook-scope classification.

## Out of scope

- Moving the unit-test task to the JUnit Platform, and therefore jqwik.
- Property tests over Compose layout, pixels or semantics — those are the instrumented and Maestro
  tiers' question.
- Performance budgets as assertions: the iteration count is fixed here; a cost regression is a
  measurement (`scripts/read_*`), not a property.
