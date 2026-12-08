# OPS-028 — The commit and CI gates cost the host less for the same findings

Milestone: `M13.5` · State: open · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A commit or a CI run reaches the same verdict on the same tree while asking the host for less: the
Python gates stop rescanning a file and stop re-reading the driver tree, the image readers read a row
once, the release-cut test stops spawning `uv` per version, the copy-paste detector is skipped when no
Kotlin changed, and the five Gradle gate tasks run as one invocation bounded to half the machine's
cores — every task, every finding and every fail-closed rule kept.

## Demo

An OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)): no screen
changes, so the demo is a run anyone can repeat. **Every measurement in this item is a before/after
pair from the same command on the same tree**, and the verdict half is a `diff` of that command's
output that shows the same findings. Measured 2026-12-07 on this host (8 logical cores, `nice -n 10`,
`/tmp` on tmpfs, PyYAML 6.0.3 with libyaml), this tree with the gitignored `reference/` checkouts
excluded — no gate reads them:

| Gate | Command | Before |
|---|---|---|
| citation gate (every commit: the hook is `always_run`) | `uv run --locked python scripts/check_doc_citations.py` | 18.8 s, 0 findings |
| Kotlin prose scanner, in isolation | `comments_only` / `without_comments` over the tree's 1772 `.kt` files (8.5 MB) | 4.27 s / 4.15 s of CPU |
| the same scanner on one large input | 1 MiB of synthetic Kotlin | 14.1 s / 14.9 s of CPU |
| Python prose scanner, in isolation | `python_prose` over `scripts/*.py` (237 files, 1.4 MB) | 0.92 s of CPU |
| Maestro output gate | `uv run --locked python scripts/check_maestro_output_assertions.py` | 19.1 s, 36.8 MB peak |
| flow parsing alone | `yaml.safe_load_all` over the 854 `.maestro/**.yaml` | 3.42 s (0.35 s with libyaml) |
| release-cut config test | `python -m unittest discover -s scripts -p release_cut_config_test.py` | 3.6 s for 11 tests, one `uv run` per version |
| frame and reader tests | `check_chrome_parts_test`, `read_terminal_margin_test` | 3.5 s, 2.5 s (each includes ~0.4 s of `uv` startup) |
| the five Gradle gate tasks | ADR-0151's measurement of one hook run, Gradle warm | 68–110 s, re-executed in full whatever changed, because `cpd` and the four `lintDebug` tasks have no up-to-date check |

1. **The citation gate, which every commit pays.** `time uv run --locked python
   scripts/check_doc_citations.py` — wall and CPU before and after, plus
   `scripts/check_doc_citations.py > before.txt` / `> after.txt` and `diff before.txt after.txt`
   empty (this tree, and a fixture tree holding one citation of every banned shape).
2. **The scanner's own cost.** `python -c` timing both functions over the tracked `.kt` files and over
   the 1 MiB synthetic input, before and after; and `kotlin_source_test.py`'s bound test red first.
3. **The Maestro output gate.** The same `time` pair, and a `diff` of its stderr over all 854 flows.
4. **The release-cut test.** The same `time` pair, its 11 tests green, and `release_cut_config_test.py`
   asking the interpreter that already carries the locked `semantic_release` for the version.
5. **The Gradle pair.** `git commit` of a Kotlin-touching change, timed before and after, with
   `--info` showing `cpd` `UP-TO-DATE` on an unchanged tree; and the same commit of a docs-only change
   showing the single hook skipped by the unchanged pattern.

The item is not `shipped` until every row above carries an after-measurement from the same command on
the same tree, every diff shows the same findings, and the full gate is green.

## Who else implements this

Every reference is ABSENT: none ships a comment-scanner gate, a flow-assertion gate or a Gradle gate
suite of this repository's shape. Four of them carry a `.pre-commit-config.yaml` and one row records
what is inside it, because stock `pre-commit-hooks` is the nearest thing a mature project has.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | `.pre-commit-config.yaml` | stock `pre-commit-hooks` (whitespace, YAML, TOML) and linters; no custom scanner, no Kotlin, no worker cap |
| `vscode` | ABSENT | — | no pre-commit gate suite |
| `vscode-jupyter` | ABSENT | — | same |
| `intellij-community` | ABSENT | — | Gradle build, no gate-cost mechanism of this shape |
| `termux-app` | ABSENT | — | same |
| `winlator` | ABSENT | — | same |
| the shipped rootfs | ABSENT | — | ships no gate |

**Count:** 0 of 7. The mechanism is this repository's own delivery concern: the references answer
nothing here, and the cost figures above are the authority.

## Implementation inventory

No reference implementation exists to port. What the executing session must open, per task:

| Concern | Files |
|---|---|
| Kotlin prose scanner | `scripts/kotlin_source.py`, `scripts/kotlin_source_test.py` |
| Python prose scanner | `scripts/script_source.py`, `scripts/script_source_test.py` |
| Citation gate call sites | `scripts/check_doc_citations.py` (`citations_in`, `unknown_adrs_in`, `main`), `scripts/check_doc_citations_test.py` |
| Maestro output gate | `scripts/check_maestro_output_assertions.py` (`fixture_of`, `seeded_sources`, `missing_fixture`, `waived`, `steps`), `scripts/check_maestro_output_assertions_test.py` |
| Image readers | `scripts/read_dialog_margin.py`, `scripts/read_chrome_parts.py`, `scripts/check_chrome_parts.py` and the frame tests that paint synthetic captures |
| Release-cut test | `scripts/release_cut_config_test.py`, `pyproject.toml` `[tool.ruff.lint.per-file-ignores]` entry for it |
| Copy-paste detector | `app/build.gradle.kts` (`tasks.register<JavaExec>("cpd")`) |
| Gradle hooks | `.pre-commit-config.yaml` (the five hooks and the `&gradle_inputs` anchor), `scripts/gradlew-jbr`, `scripts/check_gradle_hook_scope.py` (+ its test), `docs/adr/0151-*.md`, `docs/adr/0016-*.md`, `AGENTS.md`'s verification command |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Scanner shape | keep two copies of the walk; one shared span walk; one regex over the whole file | two copies already drifted once conceptually: both functions repeat 20 lines of lexing rules, so a rule fixed in one can miss the other | one private `_spans(source)` yielding `(start, stop, is_literal)`, both renderers over it — the docstrings already promise the two "share its scanner", and one walk is what makes the promise true |
| Stepping | `source[at:]` + `startswith` per character; `startswith(…, at)` per character; a token regex searched from `at` | a suffix slice per character is what makes the cost quadratic (1 MiB: 14 s); per-character `startswith` is linear but pays Python per byte (8.5 MB: seconds) | a compiled token regex searched with `pos`, so a run of code is one match and one slice; string and block-comment bodies keep their existing scanners, which already `find` their closers |
| Cost test | none; a wall-clock bound; a process-CPU bound; `tracemalloc`'s peak | a wall clock measures the host's neighbours (AGENTS.md host rules); a CPU bound is the Kotlin suite's shape, but this scanner's CPU gap measured 3× while its byte gap is 11× | `tracemalloc`'s peak for the Python scanner, and a `time.process_time()` bound for the Kotlin one, which slices its suffix and so costs time rather than memory |
| Python docstring spans | a set of every character index; sorted `(start, stop)` ranges | a set of a 1.4 MB file's indices is millions of boxed ints; ranges are O(spans) | ranges, merged into the join so a file is walked once |
| Citation gate call sites | two wrappers that each take `source` and rescan; prose computed once by the caller | the wrappers read naturally but hide a two-pass cost the gate pays on every commit | the caller scans once and hands prose to `banned_citations_in` and `unknown_adrs_in`; the `source`-taking wrappers go rather than staying as pass-throughs |
| Flow parsing | PyYAML's pure-Python loader; libyaml through `CSafeLoader` | libyaml is already in `uv.lock`'s PyYAML wheel, so the faster loader is the same pin; it is unavailable only on a PyYAML built without it | `CSafeLoader` when `yaml.__with_libyaml__`, else the safe loader, so the gate never fails for a missing C extension |
| Flow-to-driver lookup | all 499 drivers re-read per flow; one index built per run | an index is one pass over the tree and 854 lookups | one index, built by `main` and handed to `offences` |
| `:app:cpd` | `JavaExec` with the paths in `args`: no declared input, no output, so it always runs | declaring inputs can skip a run that would have found a copy in an unchanged tree — impossible, since the inputs are exactly what it reads | `inputs.files` over the source trees plus the detector's config, and `outputs.file` for a `--report-file` |
| Gradle invocations | five hooks, five `gradlew` clients; one hook, one invocation with every task | one invocation loses per-hook naming in the log, and a failure stops the build before the later tasks unless `--continue` | one `gradle-gate` hook, one invocation, `--continue` so one run reports every failing task, `--max-workers` at half the machine's cores locally |
| Worker cap | Gradle's default `nproc`; a fixed number; half of `nproc` computed by the wrapper | a fixed number is wrong on the next host | computed by the wrapper at run time, floored at 1, so the host rule holds wherever the gate runs |

Two durable decisions come out of this and become ADRs before the file is deleted: the scanner's shared
span walk as the one place Kotlin lexing lives, and the commit gate as one Gradle invocation capped at
half the cores (superseding the five-hook shape [ADR-0151](../adr/0151-the-gradle-hooks-run-when-a-commit-touches-what-gradle-reads.md)
records, with [ADR-0016](../adr/0016-name-every-gate-task-explicitly.md)'s naming rule kept).

## Gap analysis — what we already have vs what the item needs

| Concern | Ours today (file) | Needed | Gap |
|---|---|---|---|
| Kotlin prose scan | `scripts/kotlin_source.py`: two copies of the walk, each slicing the suffix per character | one linear walk | present but quadratic |
| Python prose scan | `scripts/script_source.py`: `set[int]` of every docstring index, then a per-character join | ranges, one walk | present but quadratic |
| Citation gate | `scripts/check_doc_citations.py`: `citations_in` and `unknown_adrs_in` each scan | one scan per file | present, paid twice |
| Maestro output gate | `check_maestro_output_assertions.py`: `fixture_of` reads all drivers per flow; `yaml.safe_load_all` | one index; libyaml | present, paid per flow |
| Image reads | `read_dialog_margin.surface_margins_px` builds a row one `getpixel` at a time; frame tests paint one pixel at a time | one slice per row; bands | present, small cost |
| Release-cut test | `release_cut_config_test.py`: `uv run --locked --project … semantic-release` per version | the locked module in the running interpreter | present, paid per test |
| Copy-paste detector | `app/build.gradle.kts`: `JavaExec` with no declared input/output | declared inputs and report | absent |
| Gradle hooks | `.pre-commit-config.yaml`: five hooks, five clients, default worker count | one invocation, half the cores | absent |

## Deviations

- The cost tests bound **process CPU time**, never wall time, because the host is shared: a wall clock
  there measures the neighbours' work (AGENTS.md's host rules), and the Kotlin suite's
  `StreamFoldTest` bounds thread CPU for the same reason.
- The Gradle worker cap is computed locally and never baked into the hook's entry as a constant: CI runs
  the same hook on a runner whose core count nobody here knows.

## Open decisions

None. The four this item turns on were settled with the maintainer before this PRD was written: the
session's scope (this PRD, then the scanner), the CPU-bound red test, one Gradle invocation per commit
rather than five hook-shaped ones, and `--continue` so a single run reports every failing gate task.

## Surface

| Layer | Files |
|---|---|
| `domain/model`, `domain/port`, `data/`, `ui/`, `di/` | — this item ships no app code |
| gate scripts | `scripts/kotlin_source.py`, `scripts/script_source.py`, `scripts/check_doc_citations.py`, `scripts/check_maestro_output_assertions.py`, `scripts/read_dialog_margin.py`, `scripts/release_cut_config_test.py` |
| gate tests | `scripts/kotlin_source_test.py`, `scripts/script_source_test.py`, `scripts/check_doc_citations_test.py`, `scripts/check_maestro_output_assertions_test.py`, `scripts/read_dialog_margin_test.py`, `scripts/check_gradle_hook_scope_test.py`, the frame tests |
| build | `app/build.gradle.kts` (`cpd`) |
| commit gate | `.pre-commit-config.yaml`, `scripts/gradlew-jbr` |
| docs | `docs/adr/0209-*.md` (new), `AGENTS.md`, this PRD (deleted on ship) |

## Tasks

One TDD unit each (red → green → refactor where code is written), one conventional commit each, each
closed by its own before/after timing and the `diff` of that gate's output.

- [ ] T1 — this PRD, and the ledger row's PRD cell names it. Commit `docs(prd)`.
- [x] T2 — `script_source`: docstring spans as sorted ranges, joined in one walk over the file, so
      `python_prose` no longer builds a set of every index. Red: `tracemalloc`'s peak over a 1 MiB file,
      which measured 70.5 MB against 6.1 MB after; a clock would have measured the host's neighbours,
      and the measured CPU gap was only 3× where the byte gap is 11×. Verified by byte-identical output
      on all 255 script files and 1.89 s → 0.43 s of CPU over them. Commit `perf(gates)`.
- [x] T3 — `kotlin_source`: one `_spans` walk shared by `without_comments` and `comments_only`, stepping
      by token with a searched regex instead of slicing the suffix per character. Red: the 1 MiB CPU
      bound, measured at 12.7 s and 13.0 s against 2 s, green at 0.21 s for the file's 21 tests;
      protection: every existing behaviour test unchanged, a new pair for a comment or literal that
      never closes, and byte-identical output on all 1772 tracked `.kt` files. Over the tree,
      `comments_only` fell from 5.89 s to 0.54 s of CPU and `without_comments` from 5.42 s to 0.56 s.
      Commit `perf(gates)`.
- [x] T4 — `check_doc_citations`: scan each file once, handing the prose to both searches, and drop the
      two `source`-taking wrappers rather than keeping them as pass-throughs. Red: `problems_in`'s
      counting scanner, which must be called once per file with the two messages still exact. The gate
      fell from 18.8 s to 9.1 s of wall time and from 18.5 s to 8.9 s of CPU, 0 findings before and
      after. Commit `perf(gates)`.
- [x] T5 — `check_maestro_output_assertions`: one driver index per run instead of 499 reads per flow, and
      libyaml through `CSafeLoader` when the interpreter has it. Red: three flows over two drivers must
      read the driver tree twice and read no driver afterwards, which is 6 reads and 0 on the old shape;
      every flow's fixture is identical to the one the scan found (305 placed of 854, 0 differing), and
      the gate fell from 19.1 s to 1.66 s at the same 36.8 MB peak. Commit `perf(gates)`.
- [x] T6 — the image readers and the frame tests: `surface_margins_px` reads its row in one slice through a
      new `pixel_reads.pixels_in_row`, and the frame tests paint bands with one rectangle per band instead
      of one `putpixel` per pixel. The painting was the cost: 295 ms → 0.25 ms per synthetic frame, and the
      two frame-test files fell from 3.53 s to 2.23 s and 1.93 s to 1.07 s. The reader's own loop was only
      0.7 ms of the 26 ms a 1600×1000 frame costs, because the PNG decode is the rest — measured, and said
      so rather than claimed. Commit `perf(gates)`.
- [x] T7 — `release_cut_config_test`: ask the running interpreter's locked `semantic_release` instead of
      spawning `uv run` per version, so a version costs no `uv` bootstrap and the test needs no `uv` on
      `PATH`. The 11 tests green and the file 8.5 s → 7.4 s; the ruff exemption stays, because S607 fires
      on `sys.executable` as a partial path, and its comment now says so. Commit `test(release)`.
- [x] T8 — `:app:cpd`: declare the Kotlin trees as inputs and a `--report-file` as the output, so Gradle
      skips it when no Kotlin changed; the report is the verdict, so a failing run still prints the copied
      block. Verified: up-to-date in 5 s against 37 s executed, a planted copy of 60 identical lines still
      fails with the block printed, and removing it leaves a 0-byte report and an up-to-date run. The task
      action captures a local `minimumTokens` rather than the script property, because the configuration
      cache refuses a script object reference. Commit `build(gates)`.
- [x] T9 — the Gradle hooks: one `gradle-gate` hook naming every task, one invocation through
      `scripts/gradle-gate` with `--continue` and `--max-workers` at half the machine's cores;
      `check_gradle_hook_scope.py` follows the new shape and gains two fail-closed rules — the entry must
      still name every `REQUIRED_TASKS` task, and no second hook may start Gradle. Measured over the whole
      hook set with a cold daemon: CPU 129.4 s → 101.0 s (−22 %), wall 207.1 s → 213.5 s, largest reaped
      process 130 MB → 129 MB, every hook green. The wall time is the half-cores cap the item names.
      Commit `build(gates)`.
- [ ] T10 — ADR-0209 (the gate's cost decisions), `AGENTS.md`'s documented verification command, the
      backlog row and this PRD deleted once every measurement above is recorded. Commit `docs(adr)`.

## Out of scope

- The Kotlin unit-test suite's own duration and the device flows — a commit runs neither (JD-145 owns
  the app's frame cost, and the instrumented suite is a step-level gate).
- Parallelising the Python suite across cores: the host rules cap parallelism, so a cheaper suite is the
  only lever here.
- The docs site build and the npm hooks: neither was named by the row and neither is measured above.
- Any change to *what* a gate finds. Every task keeps its findings byte for byte, which is what the
  `diff` in the Demo proves.
