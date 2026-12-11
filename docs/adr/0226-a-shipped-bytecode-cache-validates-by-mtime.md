# ADR-0226 — A shipped bytecode cache validates by mtime, and the extract restores the second it records

Status: accepted
Date: 2026-12-11

Supersedes [ADR-0013](0013-ship-bytecode-invalidated-by-checked-hash.md)'s invalidation mode.

## Context

A Space's **Run** returns on the first answered `GET api/status`
([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)),
and on `SM-X216B` the warm Stop-then-Run pair medians **3.41 s** from
`starting jupyter_server for Space base` to `jupyter_server listening on`
(`scripts/warm-start-driver.sh`, five starts).

Most of that wait is imports. A probe inside base - the image's own `python3` under the app's own
proot, importing `jupyter_server.serverapp` and then every package the image enables - reads
**1.75–1.90 s** for `serverapp` and **0.66–0.78 s** for the nine extension packages, of 2.5–2.7 s
total. The image ships about 4,900 `.pyc` compiled `--invalidation-mode checked-hash`, because the
extract stamped every file with the time it wrote it and a timestamp cache would have mismatched on
every import ([ADR-0013](0013-ship-bytecode-invalidated-by-checked-hash.md)).

A hash cache does not know the source is unchanged without reading it: every import of a module
whose cache ships opens, reads and hashes the `.py` again. Under proot each of those syscalls is a
ptrace round trip, so the boot pays it about 900 times.

## Decision drivers

- The wait being shortened is the Run's, and the boot imports the whole of `jupyter_server` and its
  extensions.
- A `.py` a person edits inside their Space must still recompile.
- One mechanism for every Python process the image starts - the server, a kernel, `pylsp` - rather
  than a shim per package.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep `checked-hash` ([ADR-0013](0013-ship-bytecode-invalidated-by-checked-hash.md)) | mtime-agnostic; nothing to get right in the extract | Opens, reads and hashes every source on every import: **0.40 s** of the boot, measured below |
| `unchecked-hash` | No validation cost at all | An edit inside a Space silently runs the old bytecode; ADR-0013 forbids it and this does not change |
| Timestamp caches, and the extract restores the archive's own mtime (**chosen**) | One `stat` per import; an edited `.py` moves its mtime and recompiles; one decision for the whole image | The extract must carry each entry's second, and every extract of every image depends on that being right |

## Decision

`TarEntryWriter` restores each regular file's modification time from the archive, after the bytes are
written (`app/src/main/java/com/jupydroid/app/data/space/TarEntryWriter.kt`,
`keepModificationTime`). Both image builds compile `--invalidation-mode timestamp`, the CPython
default, and the bundled rootfs version moves to 30 so an installed Space re-extracts.

The second has to survive the whole chain, and does: `docker export` records it, the filter that
drops debug material rewrites each member keeping its `TarInfo`, and only the extract was losing it.

## Measurement

Interleaved A/B on `SM-X216B` against the **boot pair itself**, four rounds of one warm Stop-then-Run
per side, the mode switched inside base with the image's own
`compileall -f --invalidation-mode <mode> /usr/lib/python3.12`, so both sides run the same image, the
same sources and the same build and only the caches' invalidation record differs:

| Side | Starts (ms) | Median |
|---|---|---:|
| `checked-hash` | 3405 / 3400 / 3418 / 3578 | **3409** |
| `timestamp` | 2998 / 3106 / 2998 / 3005 | **3002** |

**−0.41 s.** The import probe agrees on the same image: 2.48 s → 2.15 s (−0.33 s) for the boot's
own imports, warm page cache on both sides.

## Consequences

- Every import of the image's own modules now validates with one `stat`: the server's boot, a
  kernel's start and `pylsp`, which share the mechanism because they share the caches.
- An edit inside a Space still recompiles, because its mtime moves away from the one its cache
  records; `pip` writing into a Space's user base writes timestamp caches as CPython does.
- The extract pays one `utimensat` per regular file - 24,647 in the base image - once per bundled
  version, on the launch that re-extracts.
- A cache the image ships is only valid while the extract keeps the second it was compiled against,
  so the extractor is now load-bearing for a number nothing on screen shows. The unit test that
  guards it asserts the archive's own second survives the extract
  (`TarZstdExtractorTest.extract_restoresEachEntrysOwnModificationTime`).
- **This forbids** stamping an extracted file with the extraction's time, compiling with
  `unchecked-hash`, and any per-package import shim written to shorten the boot: the invalidation
  mode is one decision for the whole image, and the read it removes is every package's.
