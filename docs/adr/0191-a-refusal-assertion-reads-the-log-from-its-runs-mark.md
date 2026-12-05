# ADR-0191 — A refusal assertion reads the log from its run's mark

Status: accepted
Date: 2026-12-05

## Context

`tools/rootfs/sigsys_report.c` appends one line per distinct refused syscall to the file
`JUPYDROID_SIGSYS_LOG` names — a Space's `tmp/sigsys.log` — opened with `O_APPEND`. Every Space
process writes there and no start clears it: the file is the Space's history, not a session's. The
device suite's `seccompRefusalsIn(baseDir)` read the whole file and asserted it held no line
outside `{syscall=235, syscall=425}`.

A file that is a history makes that assertion age badly. On `SM-X216B`, a `syscall=439`
(`faccessat2`) line an earlier guest wrote made
`StdioLanguageServerDeviceTest.nothingWasRefusedWhileTheAdapterRan` fail while a real pylsp
session appended only the tolerated `235` (77 lines / 5261 bytes before, 78 / 5328 after). The
line is answered `ENOSYS` by the patched proot rather than killed
(`docs/architecture.md` GAP-227), so it is not a refusal this run made; six
`syscall=18446744073709551615` lines in the same file were stale too.

## Decision drivers

- An assertion must fail for a refusal its own run made, never for one an earlier session left.
- The tolerated set exists for refusals a live workload makes and survives (ADR-0004); a stale
  line is not one, so adding it there would hide the file's age for every future syscall.
- The log is shared by concurrent Space processes and carries no timestamps, so the run boundary
  has to be positional, not a search for a line.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Add `439` to the tolerated set | One-line change | Each new stale number needs another entry; a real refusal of 439 would pass silently |
| Clear the log before each run | The file then means "this run" | Truncation drops a concurrent process's reports; the log's one home is the Space, not the test |
| Take a byte mark before the run and read after it | One mechanism for every syscall and every call site; no production change | Every caller carries the mark; a replaced file needs a fallback |

## Decision

`seccompLogMark(baseDir)` returns the log's length in bytes and
`seccompRefusalsSince(baseDir, mark)` reads only what was appended after it, filtering blank lines
and the tolerated set. The mark is a mandatory argument: a caller cannot fall back to the
cumulative read. A file shorter than the mark was replaced, so all of it is read as new.

Every seccomp assertion under `app/src/androidTest/java/com/jupydroid/app/data/space/` takes its
mark immediately before its own run, and `nothingWasRefusedWhileTheAdapterRan` starts the session
it asserts on instead of reading what sibling tests left.

## Consequences

Easy: a stale line can no longer fail a test, and a new stale number needs no dictionary entry.
Hard: each new seccomp assertion must take a mark, and the two helpers are the one place the
boundary is defined. The log still grows with the Space's history — clearing the scratch belongs
to the item that bounds it, not to this assertion.
