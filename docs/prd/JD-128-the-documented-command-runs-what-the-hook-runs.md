# JD-128 — The documented local verification command runs what the commit gate runs

Milestone: `M13` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).
>
> This item ships no app capability: the repository's own documentation is the artifact, and the
> demo is the command a reader copies, which is ADR-0122's shape; the row was opened as a `JD`, so
> it keeps its id.

## Outcome

A reader who copies `AGENTS.md`'s "Local verification command" gets the same verdict a commit gets:
the list names the thirteen per-compilation detekt tasks, the ktlint source sets and the JVM test
tasks `.pre-commit-config.yaml` runs, and no aggregate task that reports paper findings the gate
never sees.

## Demo

Nothing on screen changes, so there is no Maestro flow. The item's demo is the documented command
itself, run twice on the tablet host:

1. **Red, before the fix.** Paste the `AGENTS.md` block as it stands at `f8507b7b7` and run it: it
   fails at the aggregate detekt tasks. At `f8507b7b7` the three extension aggregates are
   `:extension-api:detekt` (passing only because its baseline debt is `RequiresAnalysisApi` rules
   light mode drops), `:extensions:git:detekt` (same) and `:extensions:ai:detekt` — **red with 8
   issues**, every one a `NoAbbreviatedNames` `args` finding the module's
   `detekt-baseline-debug.xml` already holds.
2. **Green, after the fix.** Run the corrected block: `BUILD SUCCESSFUL`, exit 0.
3. `pre-commit run --all-files` is green on the same tree, so the doc's verdict and the hook's
   agree.

Both logs live in the local `evidence/` directory, never in the commit; the commit body quotes the
failing line and the successful one.

## Who else implements this

The concern is this repository's own gate: a command a contributor is told to run must be the one
the commit runs. The references are checked for a documented local command, not for our gate.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | `CONTRIBUTING.md` | seven lines pointing at Read the Docs; no local command tied to their gate |
| `vscode@3f3380c668d0` | ABSENT | `CONTRIBUTING.md` | a community guide (issues, feedback, CLA); no build or verification command |
| `vscode-jupyter@f01d80ca0aa0` | PARTIAL | `CONTRIBUTING.md` | documents `npm ci`, `npm run compile`, `npm run setup-precommit-hook`; nothing says the documented list equals what the hook runs |
| `intellij-community@406a27a8da07` | ABSENT | `CONTRIBUTING.md` | contribution policy only; no local gate command |
| `termux-app@3df69d1da197` | ABSENT | — | no contributing document with commands |
| `winlator@fb66541b93a4` | ABSENT | — | no contributing document |
| the shipped rootfs | ABSENT | — | ships no documentation of this repository's gate |

**Count:** 0 of 7 fully implement it; 1 of 7 documents commands without promising they match its hook.
The mechanism is this repository's own, so the references decide nothing here.

## Implementation inventory

| Concern | Files |
|---|---|
| The documented command | `AGENTS.md` — the "Local verification command (same as the commit gate)" block and the note under it |
| What the gate actually runs | `.pre-commit-config.yaml` — the `ktlint-check`, `detekt`, `cpd`, `android-lint` and `unit-tests` hook entries |
| The detekt hook's checked shape | `scripts/check_gradle_hook_scope.py` — refuses any detekt task token in the hook that is not per-compilation (`FULL_DETEKT_TASK`), so the hook cannot regress; the document is the unchecked copy |
| Why light mode is weaker | `docs/adr/0016-name-every-gate-task-explicitly.md`; the hook's own comment above `- id: detekt` |
| What the baselines hold | each module's `detekt-baseline-<compilation>.xml`; `config/detekt/detekt.yml`'s comment on the ratchet |
| The standing account | `docs/architecture.md` GAP-218 — says the hook names "eleven" per-compilation tasks; it names thirteen since `:detekt-rules:` and `:call-graph:` joined |

There is no reference implementation to port. The disagreement this item settles is between the two
copies in this tree — the hook's entry and the document's block.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| The detekt list | name the thirteen per-compilation tasks; keep the aggregate and add `detekt-baseline.xml`; keep the aggregate and explain it | the aggregate runs light mode: `RequiresAnalysisApi` rules drop without a word and `src/androidTest` is never read. A baseline for it stores the same debt a second time to make a weaker gate green | name the per-compilation tasks — the hook's own set, which `check_gradle_hook_scope.py` already refuses to widen; ADR-0016's rule is "never rely on an aggregate" |
| How far the mirror goes | detekt only; every task the hook names | the block already claims "same as the commit gate"; leaving out `:detekt-rules:`/`:call-graph:` ktlint and test tasks keeps the claim false for a commit that touches those modules | mirror the whole hook — the block's promise is the whole verdict, not one hook |
| The GAP-218 count | correct "eleven" to "thirteen"; leave it | the paragraph is the standing explanation a reader consults; leaving a wrong count beside the corrected list recreates the inconsistency this item removes | correct it in the same commit |
| Recurrence | add a gate comparing the block with the hook; no gate | a gate is a new script, its tests, a hook and CI wiring; the block is prose a contributor reads | no new gate — the row asks for the list to name what the hook runs, and the hook is already held by `check_gradle_hook_scope.py`; a drift gate would be an item of its own |

No new ADR: ADR-0016 already decides that a gate task is named, never an aggregate, and the hook's
comment already carries the measured reason. This item applies both to the document.

## Gap analysis — what we already have vs what the item needs

| Concern | Ours today (file) | Needed | Gap |
|---|---|---|---|
| detekt list in the command | `AGENTS.md` names the aggregates (`detekt`, `:extension-api:detekt`, …) | the thirteen per-compilation tasks | present but wrong |
| ktlint list in the command | `AGENTS.md` names the app and three extension modules | adds `:detekt-rules:` and `:call-graph:` source sets | partial |
| JVM test list in the command | `AGENTS.md` names the app and three extension modules | adds `:detekt-rules:test` and `:call-graph:test` | partial |
| Why the aggregate is absent | nothing under the block | one paragraph citing ADR-0016 and the light-mode drop | absent |
| GAP-218's count | "eleven per-compilation tasks" (`docs/architecture.md`) | thirteen | present but wrong |

## Deviations

- The demo is a command, not a screen. The item is a documentation repair, so no Maestro flow and no
  instrumented test is owed; the row's own verification clause says the documented command exiting 0
  is the gate.
- The command keeps `assembleDebug`, which no hook runs: it is the step-level build gate, and the
  block has always carried it.

## Open decisions

None. The three scoping choices — mirror the whole hook, correct GAP-218's count, add no drift gate —
were put to the maintainer with the plan and approved before this PRD was written.

## Surface

| Layer | Files |
|---|---|
| documentation | `AGENTS.md` (the command block and its note) |
| documentation | `docs/architecture.md` (GAP-218's task count) |
| durable record | `docs/backlog.md` row; this PRD (deleted on ship) |

No `domain`, `data`, `ui` or `di` change: this item ships no port and no app code.

## Tasks

- [ ] T1 — this PRD.
- [ ] T2 — `AGENTS.md`: the detekt line becomes the thirteen per-compilation tasks, the ktlint and
  test lines gain `:detekt-rules:`/`:call-graph:`, and a paragraph under the block says why the
  aggregate is not in it (light mode drops `RequiresAnalysisApi` rules, no per-compilation baseline,
  no `src/androidTest`; ADR-0016). `docs/architecture.md` GAP-218's "eleven" becomes "thirteen".
  Verify red → green by running the documented block before and after.
- [ ] T3 — the backlog row flips `shipped`, this PRD is deleted, and the next item takes `← next`.

## Out of scope

- A gate that compares `AGENTS.md` with `.pre-commit-config.yaml` — a new script, tests, hook and CI
  wiring; if the drift recurs it is its own `OPS` item.
- The `.maestro/space-packages.yaml` staleness JD-130 records — a different item, with a device flow.
- Any change to what the hooks run — `check_gradle_hook_scope.py` holds that list, and this item
  moves the document to it, never the reverse.
