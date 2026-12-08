# ADR-0209 — The gate's Gradle tasks run as one invocation, capped at half the host's cores

Status: accepted
Date: 2026-12-07

## Context

The commit gate's five Gradle groups — ktlint, detekt, the copy-paste detector, Android Lint and the
unit tests with the `androidTest` compile — were five pre-commit hooks, one `gradlew` invocation each.
ADR-0151 made them skip a commit that touches nothing Gradle reads, and named one `files` pattern as
the way to decide that; it left the five-fold shape in place.

Five clients are not five builds' worth of work: they are five clients' worth of overhead, and a client
that finds the daemon busy **starts another daemon**, so a commit that touches Kotlin ran several Gradle
builds side by side. Measured on this host, over the whole hook set from a cold daemon
(`pre-commit run --all-files`, `/usr/bin/time`):

- **Before.** 129.4 s of CPU (113.59 s user, 15.83 s sys) and 207.1 s of wall time.
- **One commit** of a change touching `app/build.gradle.kts` cost 9 min 41 s of wall time, 23 min 12 s of
  CPU and 3.5 GB at peak — the container's figures for the whole hook gate, so they include the Python
  hooks and the slot wait, but they are what a person waits through.
- **What never shrank.** Gradle executed `lintDebug` four times and `cpd` on every run with nothing
  changed (ADR-0151's measurement, 68–110 s), because neither declared an input or an output. `cpd` now
  declares them and is up to date in 5 s against 37 s executed.

## Decision drivers

- This host is shared with other repositories' work, and AGENTS.md's host rules cap a tool's parallelism
  at half the logical cores and ask for one heavy command at a time.
- ADR-0016: every gate task is named explicitly, because an aggregate that covers less passes quietly.
- ADR-0151: a commit that reads nothing Gradle reads pays nothing. A single hook keeps that rule.
- One failure report: with five hooks a commit reports the first group that fails, and the author reruns
  the whole gate to find the next.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Five hooks, one invocation each (the state before this) | A failing group names itself; hooks run in parallel | Up to five daemons building at once; five configuration passes; 129.4 s of CPU; the first failure hides the rest |
| One hook, one invocation, `--max-workers` at half the cores | One build, one configuration, one report; the host keeps half its cores | Wall time does not fall; a failing run reports every group only with `--continue` |
| One hook, one invocation, Gradle's default worker count | The least wall time | Takes every logical core on a shared host, which AGENTS.md forbids |
| Five hooks, each capped at half the cores | Keeps per-group naming | Still five clients and up to five daemons; the cap multiplies instead of applying once |

## Decision

One hook, `gradle-gate`, whose entry names every gate task and calls `scripts/gradle-gate`. That script
makes one invocation with `--continue`, so a run reports every failing group instead of stopping at the
first, and `--max-workers` at half the machine's logical cores, floored at 1, computed at run time
because CI's runner has a core count nobody here knows. The hook is `require_serial: true`, so the one
heavy command is the only one running, and it keeps ADR-0151's `files` pattern unchanged.

`scripts/check_gradle_hook_scope.py` follows the shape and got two rules stricter than the five-hook form
needed:

- the entry must name every task in its `REQUIRED_TASKS`, so a task dropped from the merged entry fails
  the commit instead of silently stopping its check — the failure mode `ktlintCheck` (which checked no
  Kotlin) and `compileDebugAndroidTestKotlin` (which nothing reached) each shipped once;
- no hook other than `gradle-gate` may start Gradle, so the merge cannot be undone a hook at a time.

`cpd` separately declares the Kotlin trees it reads and the report it writes, so Gradle's own up-to-date
check skips it when no Kotlin changed; the report is also its verdict, so a failing run still prints the
copied block.

## Consequences

- Over the whole hook set from a cold daemon, CPU falls from 129.4 s to 101.0 s (−22 %) at 207.1 s →
  213.5 s of wall time: wall time does not fall because the worker cap is the host rule, and the CPU is
  what the other repositories on this host paid for.
- A commit reports every failing group in one run, and CI runs the same one hook with `--all-files`.
- Adding a gate task means editing one entry and one list, and the second is checked against the first.
- The per-group hook names are gone from the log; the failing Gradle task names its group instead.
