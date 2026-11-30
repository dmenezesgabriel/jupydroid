# AUD-016 — The call graph walked from every entry point to its leaves

Milestone: `M13` · State: in-progress · Depends on: `AUD-015` · Closes: —

> An **audit** item, so this is not `_TEMPLATE.md` filled in. What an `AUD-NNN` ships is a
> *measurement* rather than a screen
> ([ADR-0067](../adr/0067-a-parity-ledger-stores-verdicts-and-produces-its-counts.md)), so the
> template's Outcome, Demo, Maestro flow and domain→port→adapter Surface are replaced by what is
> examined and the command that reproduces each number. The two load-bearing sections stay: a row
> per reference, and a gap analysis against our own code.
>
> **Deleted when the item closes.** Its durable residue is the ledger section, an ADR per
> `undocumented` verdict, a `GAP-NNN` per `absent` one, the fix items it names and the code
> comments — nothing else ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## What is examined

One area — **our own runtime call graph and the concurrency surface behind it** — taken through
four questions at once, never four sweeps: what the references offer for regulating asynchronous
work, what we built and what each path costs, where we differ and *why*, and whether each path is
sound in growth, branching, failure handling and coupling. Three measurements, one per question the
backlog row names:

| # | Measurement | The predicate it produces |
|---|---|---|
| 1 | **The walk** | every entry point traced *deterministically* to its last dependency — a resolved call graph over a Kotlin front end, never a name-matched grep |
| 2 | **The cost** | asymptotic cost read off the walk: loops, recursion and per-element work on each reachable path, and whether it runs per event, per frame or per message |
| 3 | **The races** | shared mutable state surveyed: every mutable site reachable from more than one dispatcher or thread, and what (if anything) confines it |

The repair vocabulary is part of the measurement, not an afterthought: a finding's repair reaches
first for **throttle, debounce, exponential backoff, queue limits and conditional updates** — the
primitives the references own and we do not.

**Entry-point taxonomy — the item's first pin.** An entry point is where control enters our code
from the platform, the runtime or a library callback. Four families, each pinned to a predicate the
census can count at T1:

| Family | What counts | Example |
|---|---|---|
| Platform callbacks | overrides of `Application`, `Activity`, `BackupAgent`, `FileProvider`, lifecycle observers and uncaught-exception handlers | `MainActivity.onCreate` |
| UI events | public methods on a ViewModel that a composable callback invokes | `EditorViewModel.runCell` |
| Runtime-invoked bodies | the lambda bodies of `launch`, `async`, `collect`/`onEach`, `LaunchedEffect`, `DisposableEffect`, `rememberCoroutineScope` — the runtime invokes them, no call site does | `applicationScope.launch { … }` |
| Recomposition | `@Composable` functions — the runtime re-invokes them on state change (joins or not: open decision 1) | `EditorScreen` |

**Found while scoping — measured, not guessed.** Facts that shape the mechanism and the tasks:

- The main-source Kotlin tree is **743** `.kt` files across `app/src`, `extension-api/src` and
  `extensions`; the runtime graph is those files, not the test sources.
- **35** platform/lifecycle callback overrides in main.
- **283** `launch`/`async`/`collect` sites in main — every one is a runtime-invoked entry body.
- **168** `MutableStateFlow`/`MutableSharedFlow`/`Channel`/`stateIn` declarations in main; **41**
  `Mutex`/`synchronized`/`Atomic*` sites; **28** `object` singletons.
- **429** `@Composable` functions; **53** `Dispatchers.IO` references against **4**
  `Dispatchers.Main`; **26** explicit `Thread`/`Handler` constructions.
- **12** `delay(` sites; **44** `while (true)`/`isActive` loops; **2** `.conflate(` — and
  **zero** `.debounce(`, zero exponential backoff, zero queue limits in main. The repair vocabulary
  the row names has no home in the tree at all.
- `scripts/read_port_surface.py`'s own docstring states the wall this audit must not hit: *"A name
  reached through a variable (`gateway.execute(...)`) cannot be resolved to its declaration without
  a Kotlin front end."* The walk is resolved or it records what it could not resolve — never a
  silent name match.
- detekt `2.0.0-alpha.5` ships `detekt-kotlin-analysis-api` and
  `detekt-kotlin-analysis-api-standalone` (`StandaloneAnalysisAPISessionBuilder`) — already in the
  lockfile, so a resolved walk rides artifacts already in the tree. `.pre-commit-config.yaml`
  already documents that `@RequiresAnalysisApi` rules run on the per-compilation detekt tasks and
  are dropped in light mode, which is the second mechanism candidate.
- `:detekt-rules` exists (AUD-015) with Kotlin PSI rules, rule tests and a ServiceLoader registry —
  the home a census rule can join.

**Carried in.** The runtime paths the app ships (the cold path, idle shutdown and the terminal in
[`runtime-views.md`](../architecture/runtime-views.md) §6.2–6.5) are what the walk walks; the
produced-measurement convention and the module wiring are AUD-015's.

## The surface, produced

Never stored (ADR-0067). Every count below is the command beside it, run over main sources:

```sh
# the tree the walk walks — main sources only, the runtime graph
find app/src extension-api/src extensions -name '*.kt' -path '*/main/*' | wc -l          # 743
# entry-point families, raw material only — the AST/AA count is the measurement
grep -rno "override fun on[A-Z][A-Za-z]*" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*') | wc -l   # 35
grep -rnoE "\.(launch|async)\b|\.collect\b|collectLatest" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*') | wc -l  # 283
grep -rnoE "MutableStateFlow|MutableSharedFlow|Channel<|\.stateIn\(" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*') | wc -l  # 168
grep -rnoE "Mutex\(|synchronized\(|Atomic(Boolean|Integer|Long|Reference)" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*') | wc -l  # 41
grep -rno "@Composable" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*') | wc -l  # 429
# the regulation primitives — the repair vocabulary's presence today
grep -rnoE "\.debounce\(|\.conflate\(|\.sample\(" $(find app/src extension-api/src extensions -name '*.kt' -path '*/main/*')
# the mechanisms a walker can ride, both already resolved in the build
ls ~/.gradle/caches/modules-2/files-2.1/dev.detekt/detekt-kotlin-analysis-api*/*/*/*.jar
sed -n '239,252p' .pre-commit-config.yaml
```

## Who else implements this

Verify by reading code; cite `<project>@<sha> <path>` (pinned SHAs in [`../README.md`](../README.md)).
The question has two halves: does any reference **ship a call-graph walker** (the machinery this
audit builds), and what does each own of the **repair vocabulary** (the primitives a finding reaches
for). An absence across all seven is itself the finding.

| Reference | Ships a walker | Regulation machinery it owns | Approach in one line |
|---|---|---|---|
| `vscode` | no | full | `src/vs/base/common/async.ts` — `Throttler`, `Delayer`, `ThrottledDelayer`, `RunOnceScheduler`, `Sequencer`, `Barrier`, `Limiter`, `Queue`; `src/vs/base/common/event.ts` — `debounce`/`throttle` on event streams. Its `build/checker/layersChecker.ts` is a layering checker, not a call graph |
| `vscode-jupyter` | no | partial | `src/platform/common/utils/async.ts` — its own `Throttler`, `Delayer`, `ThrottledDelayer`, `PromiseChain`; `src/platform/common/decorators.ts` — `debounce`/`throttle` method decorators |
| `jupyterlab` | no | partial | `@lumino/polling`'s `Poll` (backoff-capable polling) imported at 22 sites (`packages/filebrowser/src/model.ts:19`, `packages/services/src/event/index.ts:7`, …); `packages/coreutils/src/activitymonitor.ts` — `ActivityMonitor` (idle detection by timeout) |
| `intellij-community` | no | full | `platform/ide-core/src/com/intellij/util/ui/update/MergingUpdateQueue.kt` (coalescing queue), `platform/ide-core/src/com/intellij/util/Alarm.kt` and `platform/ide-core/src/com/intellij/util/SingleAlarm.kt` (scheduled merging), `platform/util/concurrency/src/com/intellij/util/concurrency/NonUrgentExecutor.java`, and `platform/util/src/com/intellij/util/ui/EdtInvocationManager.java` (thread confinement) |
| `termux-app` | no | partial | `Handler.postDelayed` scheduling in `terminal-view/src/main/java/com/termux/view/TerminalView.java:1338,1475` and `termux-shared/src/main/java/com/termux/shared/termux/extrakeys/ExtraKeysView.java:556` |
| `winlator` | no | partial | `Handler`-driven loops and epoll waits — `app/app/src/main/java/com/winlator/winhandler/WinHandler.java`, `app/app/src/main/java/com/winlator/xconnector/XConnectorEpoll.java` |
| the shipped rootfs | n/a | n/a | the server side owns `PeriodicCallback`-class scheduling in `jupyter_server`; it is the server's machinery, not a client repair primitive |

**Count:** 0 of 7 ship a call-graph walker; 4 of 7 own a named regulation primitive set (vscode,
vscode-jupyter, jupyterlab, intellij). What that says: the walk is *our* machinery, built the way
AUD-015's census was — the references give the repair vocabulary, not the measurement. The primitive
sets disagree in home (a utility module in vscode, method decorators in vscode-jupyter, an external
polling package in jupyterlab, platform queues in intellij) — which is open decision 6.

## What already exists — reuse, never rebuild

- **`:detekt-rules`** — a plain JVM module carrying the repository's ruleset, Kotlin PSI rules, their
  fixtures and `detekt-test-utils` harness; a ServiceLoader registry means a census rule is one map
  entry, not a wiring change. The module's own source passes the same gates it helps enforce.
- **The Kotlin front end, resolved** — `detekt-kotlin-analysis-api-standalone` provides
  `StandaloneAnalysisAPISessionBuilder`; `detekt-kotlin-analysis-api` provides the `Ka*` API. Both
  are in the lockfile already, so the walk adds no new dependency family.
- **The `@RequiresAnalysisApi` route** — detekt 2.x marks rules that need resolution; the
  pre-commit detekt entry already runs the per-compilation tasks that execute them (the aggregate
  and `*SourceSet` tasks run light mode and drop them — stated in `.pre-commit-config.yaml`).
- **`scripts/read_port_surface.py`** — the produced-measurement shape, the "a zero is the finding"
  discipline, and the documented wall a name walk hits without a front end.
- **`scripts/kotlin_source.py`** — the comment-blanking scanner, for the census's text half where a
  rule or AA walk is not the right tool.
- **`scripts/check_gradle_hook_scope.py`** — every tracked file is a Gradle input or a named
  non-input, so a new module or root file cannot arrive unclassified; the gate fails until the
  pattern claims it.
- **`ArchitectureGuardTest`'s planted-violation red proof** — the shape a Kotlin-side gate proves
  it fails closed without a suite.

## Gap analysis — ours today

| Question | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The walk | nothing resolves calls; `scripts/read_port_surface.py` refuses the name walk by design | none ships a walker | **absent** — our machinery, built here |
| The cost | nothing reads asymptotic cost off a path | none | **absent** |
| The races | 41 `Mutex`/`synchronized`/`Atomic*` sites, 168 flow declarations, no survey of who writes from where | `intellij-community@406a27a8 platform/util/src/com/intellij/util/ui/EdtInvocationManager.java` (confinement) | **absent** |
| Repairs | 2 `.conflate(`, 0 `.debounce(`, 0 backoff, 0 queue limits in main | `vscode@3f3380c6 src/vs/base/common/async.ts` | **absent** — no home for the primitives |

State: absent on all four. This item builds the measurement first; the repairs it finds become
`GAP-NNN` rows and `JD-NNN` items with their own sessions and demos.

## Deviations

- **Main sources only.** The runtime call graph is what ships; test sources are not on it. A path
  that only a test reaches is not a runtime path.
- **No tree-sitter.** AUD-015's reason holds here: a grammar that predates the Kotlin 2.4 syntax
  this tree uses would silently shrink the walk, and a measurement cannot fail quietly.
- **Compiler-generated edges are recorded, not dropped.** A `suspend` call compiled into a state
  machine, a Compose lambda, a `::` function reference and a callback stored in a field are edges the
  walker may not resolve statically. Each is recorded as an *opaque edge* with its site; the
  measurement states what it could not resolve rather than reporting a smaller graph as complete.
- **The walker is a measurement, not a commit gate** (the `read_port_surface.py` precedent). Whether
  any part of it becomes a gate is decided at T4 by its cost and stability, not assumed now.

## Open decisions

- **Entry-point taxonomy at the edges** — does every `@Composable` body count as a recomposition
  entry, or only the screen-level ones; is every `collect` lambda an entry or only the top-level
  ones; does a ViewModel's `init` block count. Pinned at T1 as fixture Kotlin, each family proving
  what counts and what does not.
- **Resolution semantics** — interface dispatch (an interface call resolves to the declaration;
  the walk expands to every implementation), `::` references, delegation, Compose compiler output.
  Pinned at T1 by the fixture's expected edge set.
- **The walker's home** — a standalone AA program in a plain-JVM module (or a `main` in
  `:detekt-rules`) versus a `@RequiresAnalysisApi` detekt extension. Decided at T1 by the spike:
  whichever resolves a real entry point to a leaf with the smaller, testable surface.
- **How asymptotic cost is recorded** — a verdict per entry point in the ledger, with the read
  (loops, recursion, per-element work, IO on the path) named beside it; the machine's role is the
  walk, the reader's role is the cost.
- **How the race survey classifies** — dispatcher confinement, `Mutex`/`Atomic`, or genuinely
  unconfined; what counts as a `defect` versus an `undocumented` adaptation.
- **Where the regulation primitives live if the audit proves a need** — a `domain/` utility, a
  `data/` adapter, or the call site itself; decided when a finding demands one, not before.

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] **T1 — the entry points pinned, the walk spiked.** The four families' predicates written as
  fixture Kotlin per open decision 1; the census produced over the real tree with tests (a fixture
  tree yields exactly the expected list; the real tree yields a stable count). The walk mechanism
  spiked end-to-end: a standalone AA session (or the `@RequiresAnalysisApi` route) resolving one
  entry point's calls through our code to a leaf, unit-tested on a fixture and run once against a
  real entry point. A mechanism that fails here falls back to the census-plus-ledger walk with every
  opaque edge recorded, before four measurements are written on it. The mechanism choice becomes an
  ADR; any new module/root is classified in `check_gradle_hook_scope.py`.
- [x] **T2 — the walk.** Every entry point walked; the per-entry-point reachable leaf set and the
  cost read land in the ledger as a produced command and its output. The `## Call graph — AUD-016`
  section lands in `parity-ledger.md` with the Areas row.
- [x] **T3 — the race survey.** The shared mutable state census and its dispatcher/confinement
  analysis, per open decision 5; verdicts per site.
- [x] **T4a — the walk expands interface dispatch.** A call through one of our own interfaces stops
  at the interface declaration, so the implementations' bodies are never walked and no context
  reaches them — 443 edges in the produced report target `domain/port`, and it is one of the three
  mechanisms behind the 140 `INHERITED_UNRESOLVED` sites. A fixture pins an interface with a default
  body and two implementations; the walk and the context pass share one target decision, so a
  resolved call reaches the declaration and every override. Both measurements are re-run and the
  ledger's walk and race numbers replaced with the produced ones.
- [x] **T4b-1 — the lock-operand defect.** A lock acquisition is counted as an access, so
  `synchronized(site)` reports `INHERITED_UNRESOLVED` (`JupyterSpaceServers.servers`: 3 paths
  `lock=servers`, 3 `lock=-`) — the fix and its fixture, then `--races` re-run and the ledger's
  race numbers replaced with the produced ones.
- [x] **T4b-2 — the publish-after-lock defect.** `DiskRecentDocumentsRepository` publishes its
  flow after the file lock is released, so two concurrent records can lose one — a red-first fix.
- [x] **T4b-3 — the remaining verdicts.** The `INHERITED_UNRESOLVED` production sites left after
  T4b-1 and the `UNCONFINED` site are hand-read and given per-site verdicts; the race table is
  updated.
- [x] **T4b-4a — the containers and the socket references they pair with.** The seven
  non-thread-safe containers (`KernelSessionRegistry.tracked`,
  `NotebookBreakpoints.byCell`/`.everArmedCells`, `BaseSpaceKernelDebugger.attachedSessions`,
  `IssuedSessions.ids`, `CellDumpCache`'s two maps) and the two `trackedSockets` fields whose
  clear-and-swap is one step with the set beside them get a confinement, one mechanism per site
  shape rather than a patch per site: a monitor where the invariant spans fields or the map's
  insertion order must survive (`tracked` is what `running()` lists), a concurrent map where the
  critical section spans a suspension (`CellDumpCache`'s fetch is suspend, so no monitor can hold
  it). Red first wherever a test can fail — the containers' lost update is the candidate; the
  `--races` re-run is the produced proof where it cannot, the shape T4b-3's own field took. The
  mechanism choice becomes an ADR with this unit.
- [x] **T4b-4b — the single-reference fields and the inbound job.** `NotebookCellRuns.interrupting`,
  `NotebookDebugger.stoppedSession`, `NotebookHistory.wrote`, `NotebookKernelSession.preferredKernel`
  and `.opened`, `NotebookPersistence.notebook` and `.gone`, and `SiblingSpawnSession.serve.inbound`
  confined or published: an `AtomicReference`/`AtomicBoolean` per site, its compound updates as
  `getAndSet`/`compareAndSet`/`updateAndGet` — the conditional-update primitive the row names. The
  produced proof is the `--races` re-run; a test that can fail comes first where the behaviour is
  observable. A ninth site, `NotebookPersistence.stamp`, joined while reading the class: the survey
  read it `DISPATCHER_CONFINED`, but a retained run's checkpoint calls `persist` from `kernelScope`
  while `adopt` writes the stamp on main.
- [ ] **T4c — the verdicts.** Per finding: the reference verdict, the our-state verdict and the
  obligation — `absent` → `GAP-NNN` (next free ≈ `GAP-219`), `undocumented` → an ADR, `defect` → a
  red-first fix in its own task above. The walker's gate status decided here (open decision in
  Deviations), on its measured cost and stability.
- [ ] **T5 — close.** The Areas row set to `examined`; the fix items named as `JD-NNN` rows (next
  free ≈ `JD-114`) if the findings warrant repairs of their own; this PRD deleted per ADR-0001; the
  backlog row edited and `← next` moved to `AUD-017`.

## Out of scope

- **Building the repairs.** Findings become `GAP-NNN` rows and `JD-NNN` fix items with their own
  sessions, PRDs and demos; this slice fixes only `defect`s, red first.
- **AUD-017's device profiling** — memory, CPU and storage measured on the install devices is a
  different measurement on different evidence.
- **Test sources** — see Deviations.
- **A Maestro flow** — nothing on screen changes; the reproducing command is the evidence (the
  `AUD-NNN` exception to the device gate).
