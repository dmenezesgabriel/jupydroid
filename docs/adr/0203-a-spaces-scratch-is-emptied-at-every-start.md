# ADR-0203 — A Space's scratch is emptied at every start

Status: accepted
Date: 2026-12-06

## Context

A Space is its own system (ADR-0073), so it has a scratch directory of its own: `SpaceDirs.tmp`
(`app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`) is every Space process's `TMPDIR`
(`SpaceRuntime.environment`), and the SIGSYS handler's log is written there too. Three things fill
it and none of them cleans up: proot writes one `proot-<pid>-XXXXXX` directory per process it
starts, a killed interpreter leaves its `ipykernel_*` scratch, and the SIGSYS log only appends.

The start already clears `run/` (`SpaceDirs.clearRuntime`, called from `prepareWritableDirs` in
`JupyterServerLauncher`) because a killed server's `jpserver-<pid>.json` would advertise a dead port
(ADR-0128), and because the finished run's log is archived first (ADR-0167). `tmp/` had no half.

Measured on the tablet before this decision: `files/spaces/base/tmp` held 27 entries and 117 KiB,
22 of them `proot-*` directories left by processes that were over; the footprint audit's earlier
install read 163.4 MB there. Nothing on screen said any of it.

Measured on the same tablet with the clear in place, three start/stop cycles: the first start took
the directory from 129 KiB (the 22 stale `proot-*` directories of earlier runs) to 7 KiB and two
entries — the running server's own `proot-*` directory and the SIGSYS log — and that server's
graceful Stop left 4 KiB in one entry, the log. Cycles two and three started from 15 KiB seeded by
the driver and landed on the same 7 and 4 KiB: nothing accumulated per cycle.

Winlator, the reference with the same shape — one container per directory, proot underneath - clears
its own `files/tmp` at every environment's start
(`winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40 app/app/src/main/java/com/winlator/xenvironment/XEnvironment.java:46-58`,
`startEnvironmentComponents`) and the rootfs's `/tmp` when the container's activity launches
(`XServerDisplayActivity.java:490`). The desktop references do not own a scratch at all: VS Code,
JupyterLab, vscode-jupyter, IntelliJ IDEA and Termux leave `/tmp` to the operating system, so there
is no second mechanism to weigh against this one.

## Decision drivers

- **Safety first**: clearing is only honest at a moment when nothing of that Space is alive.
- A start is already the one place that prepares the writable half; no new lifecycle act.
- One meaning of "cleared": `run/` and `tmp/` go through the same primitive and the same read-back.
- No root and no `du`: the app owns the tree, so it can delete it itself.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Empty `tmp/` at every start | The moment nothing of the Space is alive; the same call site that already empties `run/`; the reference's own moment | A long single run can still grow `tmp/` until the next start |
| Empty `tmp/` at Stop | Also a quiet moment | Stop must not depend on a process having exited cleanly, and a force-stop or an app death never reaches it — the residue this exists for is exactly what a crash leaves |
| A size cap or a sweeper while a Space runs | Bounds a single long run | Deleting a file a live kernel or a build is writing is not a policy any reference makes, and `TMPDIR`'s users cannot be asked which files matter |
| Never clear it | No risk at all | The measured growth: a set of `proot-*` directories per start, forever |

## Decision

`SpaceDirs.clearScratch()` empties `tmp/` at every start, beside `clearRuntime()`, through the same
`deleteTreeUnlinkingLinks` primitive and the same read-back check.

Both directories are cleared by one private `clear(dir)`, so they cannot drift on what "empty"
means. The primitive is `Files.delete` and never `File.deleteRecursively()`: that fold answers
`delete() || !exists()`, and on Android both are false for a socket or a FIFO it did not remove — a
killed server's entries survived every start while it returned success (`SpaceRunClearDeviceTest`).

The directory itself is kept, not removed: a process that still names it through `TMPDIR` — the
language server is the one that can outlive a server stop (ADR-0199) — names a directory that
exists at every moment, and re-creating it is not something a start has to remember.

## Consequences

- A start loses whatever a dead run left in `tmp/`, and nothing reads any of it back: the app owns
  no file there except the SIGSYS log, every Space process's temp file is written and consumed
  inside one run, and `SpaceRuntime` only ever names the directory.
- The SIGSYS log is truncated at each start, so a refusal assertion must mark the run it starts and
  read only what was appended after the mark — the discipline ADR-0191 already requires, and every
  seccomp assertion in `app/src/androidTest` marks after its Space's server has started.
- The workspace, `pkgs/` and `run/` are untouched by this decision; `run/` keeps its own clear and
  `server-logs/` keeps its cap (ADR-0167). The developer's home is theirs.
- A single long run may still grow `tmp/` without bound. Bounding that needs a mechanism that knows
  which files a live process is using; when it is built it is its own decision, not an extension of
  this clear.
- The clear can fail a start, in the same words and for the same reason `run/`'s does: an entry that
  could not be removed is named in the failure rather than left beside the new run's own files.
