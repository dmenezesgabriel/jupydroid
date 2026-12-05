# JD-127 — The seccomp assertion reads only the run it names

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

`seccompRefusalsIn` no longer reads every refusal the Space ever logged. A test takes a mark on the
shared, append-only `tmp/sigsys.log` before its own run and asserts on what was appended after it, so
a refusal an earlier session left in the file cannot fail the test — and a refusal this run really
made cannot pass it.

## Demo

Nothing on screen changes; the item's own verification is the instrumented suite on the tablet. Run by
the agent, not a human.

1. At the item's start commit, on `SM-X216B`, seed a stale line into the shared log and run
   `StdioLanguageServerDeviceTest#nothingWasRefusedWhileTheAdapterRan`: the old assertion fails listing
   the stale `syscall=439`, which this run did not make.
2. After the change, the same method, with the same seeded line, answers `OK (1 test)`: it read only
   the bytes appended after its mark, which are the tolerated `syscall=235` alone.
3. The whole `StdioLanguageServerDeviceTest` class answers `OK`, and every other seccomp assertion in
   the suite passes with the stale line still in the file.
4. `SeccompRefusalLogTest` pins the helper's contract on a temp file: a stale line before the mark is
   invisible, a line after it is returned, tolerated lines and blanks are filtered, and a mark past
   EOF reads the whole replaced file.

## Who else implements this

No reference ships this repository's device suite, so there is no API or screen to compare against.
The only row with a real answer is the shipped rootfs, whose reporter appends the lines being read.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | — | ships no Jupydroid device test of a Space's seccomp log |
| `vscode@3f3380c668d0` | ABSENT | — | same |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | same |
| `intellij-community@406a27a8da07` | ABSENT | — | same |
| `termux-app@3df69d1da197` | ABSENT | — | a terminal app, not this test suite |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | PRESENT | `tools/rootfs/sigsys_report.c` | opens `$JUPYDROID_SIGSYS_LOG` with `O_APPEND` and writes one line per distinct refused syscall |

**Count:** 1 of 7, and that one is the producer, not a comparable consumer. The references answer
nothing here: this is our test harness reading our own reporter's log.

## Implementation inventory

No reference implementation exists to port. The files the executing session must open:

| Concern | Files |
|---|---|
| the assertion and its helper | `app/src/androidTest/java/com/jupydroid/app/data/space/SpaceProcessRun.kt` (`seccompRefusalsIn`, `TOLERATED_REFUSALS`) |
| the named test | `app/src/androidTest/java/com/jupydroid/app/data/space/StdioLanguageServerDeviceTest.kt` (`nothingWasRefusedWhileTheAdapterRan`) |
| the producer | `tools/rootfs/sigsys_report.c` — `O_APPEND`, one line per distinct syscall per process |
| where the log's path is set | `app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt` (`sigsysHandler`, `SIGSYS_LOG`) |
| the same cumulative read at other call sites | `ConsoleScriptDeviceTest`, `LanguageServerDeviceTest`, `PythonInterpreterDeviceTest`, `BusyBoxAppletsDeviceTest`, `ApkInstallDeviceTest`, `PerSpaceRuntimeDeviceTest`, `ProotRuntimeProbeDeviceTest`, `TerminalSpawnProbeDeviceTest` |
| the measurement that decides scope vs tolerate | `docs/architecture.md` GAP-227's paragraph, and the rerun on `SM-X216B` recorded under this item's evidence |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| how the stale line is handled | tolerate `439` beside `235`/`425`; read only the run's refusals | tolerating hides this file's age from every future refusal too, and 439 is not produced by a current run; scoping costs one mark per test | **scoping**, because the measurement appended only the tolerated `235` (77 lines/5261 bytes before, 78/5328 after), and the file's first line is the stale 439 |
| what delimits a run | truncate the log first; a byte mark; a line count | truncating the shared log drops a concurrent process's reports; a line count splits a concurrently written line; a byte mark cannot | **a byte mark**, because the reporter appends whole lines with `O_APPEND` and the log is shared by every Space process |
| how the mark reaches callers | optional argument defaulting to the whole file; mandatory argument | optional keeps the defect available and silent; mandatory edits nine call sites once | **mandatory**, so a caller cannot forget it and reintroduce the bug |
| where the test runs | rely on sibling tests having started pylsp; start its own session | relying on siblings is what made the test order-dependent; starting one costs a few seconds | **its own session**, so the assertion covers the run it names |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| the reporter's line | `tools/rootfs/sigsys_report.c` writes `SIGSYS seccomp-refused syscall=<n> …` | — | complete |
| the tolerated set | `SpaceProcessRun.kt` names `235` and `425` with their causes | — | complete |
| the run boundary | none: `seccompRefusalsIn(baseDir)` reads the whole file | — | **defect**: a stale line fails every later test |
| the named test's own run | `nothingWasRefusedWhileTheAdapterRan` starts no session; it reads whatever siblings left | — | **defect**: order-dependent and unable to name its own run |
| the other eight call sites | same whole-file read | — | same defect, reached through the same helper |

## Deviations

None. The assertion keeps its message and its tolerated set; it narrows what it reads.

## Open decisions

Settled by the measurement above: 439 is an earlier guest's line, answered `ENOSYS` by the patched
proot rather than killed, and a pylsp session appends only the tolerated `235`. The item therefore
takes the run-scoped branch and does **not** add 439 to the tolerated set. ADR-0191 records the
decision and the reading.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — (the log's producer is unchanged) |
| `data/fake` | — |
| `ui/<screen>` | — |
| `di/AppContainer` | — |
| unit tests | `app/src/androidTest/java/com/jupydroid/app/data/space/SeccompRefusalLogTest.kt` (new; file I/O only, no Space) |
| instrumented tests | `SpaceProcessRun.kt`, `StdioLanguageServerDeviceTest.kt`, and the eight other call sites named above |
| `.maestro/` flow + `scripts/` driver | — (no screen changes; the item's reproduction is the instrumented test) |

## Tasks

- [ ] T1 — a refusal assertion reads only the refusals appended since its own mark, at every call
  site, with the seeded stale line red before the change and green after it on `SM-X216B`; verified
  by `SeccompRefusalLogTest` and by the seeded `nothingWasRefusedWhileTheAdapterRan`, plus the
  appended-region measurement above. Commit `test(space)`.

## Out of scope

- Repairing the diagnostics gap GAP-227 is about — the stale seccomp line was only the reason its
  device tests read red.
- Any change to `sigsys_report.c`, the tolerated set, or the log's path — the producer is correct.
- Clearing `tmp/` on a start — [`JD-118`](../backlog.md) owns the Space's scratch.
