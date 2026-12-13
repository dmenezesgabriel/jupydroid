# JD-146 — A Space's first extraction costs what several writers can do

Milestone: `M4` · State: in-progress · Depends on: — · Closes: GAP-242

## Outcome

A fresh Space is ready sooner: the image and the glibc overlay are unpacked by several writers over
disjoint paths instead of one ordered writer, so the wait between tapping Create and the Space
appearing, and between tapping Run and the server starting, is shorter on the tablet.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The create's progress bar rises to 1 as the archive is consumed; it never goes backwards, and it keeps moving while writers are busy (the fraction is the decoder's own stream position). |
| Empty (with actionable CTA) | — (no screen changes; a create always has an archive to unpack) |
| Error (cause + recovery / retry) | A refusal (an entry that would write outside the Space) is the same `IllegalArgumentException` naming the entry, and the staging directory is cleared so the retry starts clean. |
| Success | The Space is a complete tree: `numpy` and `duckdb` import in a cell, links are links, executables are executable, and each file keeps the archive's own second. |
| Persisted after kill & relaunch | The extracted tree is on disk; a relaunch opens the same Space with nothing re-extracted. |
| Layouts & accessibility | — (no layout is touched) |
| Paired follow-up | — |

## Demo

1. Cold start the tablet's app, tap **New Space**, name it, tap **Create**: the progress bar moves
   until the Space appears. Record the wall time and a screenshot mid-extract.
2. Tap **Run** on the new Space: it starts, and `installing Space …` → `starting jupyter_server …`
   in logcat is the gnu overlay's extraction.
3. Open it and run `%pip install duckdb`, then a cell reading `import numpy, duckdb` and printing
   both versions - the tree the fan-out wrote is complete and importable.
4. Kill and relaunch: the Space opens with its tree already there.

Run on SM-X216B: only arm64 ships a rootfs, and a cell is what proves the tree.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `winlator@fb66541` | ABSENT | `app/app/src/main/java/com/winlator/core/TarCompressorUtils.java` | one thread walks the archive and writes each entry as it arrives; hard links are not handled at all |
| `termux-app@2d5ee1c` | ABSENT | `app/src/main/java/com/termux/app/TermuxInstaller.java` | a bootstrap zip unpacked on one background thread |
| `jupyterlab@7f0e6906` | N/A | — | no archive to unpack: the server arrives by pip |
| `vscode@3f3380c6` | N/A | — | no archive to unpack |
| the shipped rootfs | — | `usr/lib/python3.12/site-packages/` | 24,647 files, 431,139,706 B in the image; 13,949 files, 172,722,595 B in the gnu overlay; **0 hard links, 0 duplicate paths, 0 members under a link**, so the fan-out's conditions hold on both payloads |

**Count:** 0 of 2 archive-extracting references fan out. The measurement, not a reference, decides
this: ADR-0079 measured four writers at 9.8 s against 11.9 s for one and declined the fan-out only
for archive order.

## Implementation inventory

| Concern | Files |
|---|---|
| Decoder | `app/src/main/java/com/jupydroid/app/data/space/TarZstdExtractor.kt` |
| One writer | `app/src/main/java/com/jupydroid/app/data/space/TarEntryWriter.kt` |
| The guard, kept | `app/src/main/java/com/jupydroid/app/data/space/ArchiveContainment.kt` |
| Callers on the user path | `data/space/SpaceImageInstaller.kt` (a create), `data/space/SpaceGnuImageInstaller.kt` (a start) |
| The measurement | `app/src/androidTest/java/com/jupydroid/app/data/space/ExtractProbeDeviceTest.kt`, `scripts/read_rootfs_payload.py` |
| Tests | `app/src/test/java/com/jupydroid/app/data/space/TarZstdExtractorTest.kt`, `TarZst.kt` |

## Tasks

- [ ] **T1 — Several writers over disjoint paths, links deferred, the guard kept.** `TarZstdExtractor`
      dispatches each entry to `hash(destination) % writers`; a symlink is applied as a barrier
      before the next entry is dispatched, hard links are applied after the writers join, progress
      moves to a conflated channel drained by its own coroutine. Red first: every entry of a split
      archive lands; a path listed twice keeps the last content; a hard link whose source the archive
      lists later materialises; a hard link whose source is still in flight materialises; an entry
      under an in-root symlink lands where that link points.
- [ ] **T2 — The numbers, and the ship.** `ExtractProbeDeviceTest` reports the shipped extractor at
      1/2/4/6 writers over both blobs and the writer count is chosen from it; a fresh Space runs a
      cell importing `numpy` and `duckdb`; the ADR, the backlog row, the GAP paragraph.

## Out of scope

- The archive format (ADR-0012), the mtime/exec-bit work (ADR-0226), and extracting the two archives
  concurrently: base's `clearImage` deletes `opt`, so racing the gnu overlay would delete it mid-extract.
- Dynamic least-loaded dispatch: measurement of a static hash partition decides whether balance is
  worth the machinery.
