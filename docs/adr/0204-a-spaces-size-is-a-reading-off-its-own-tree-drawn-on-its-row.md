# ADR-0204 — A Space's size is a reading off its own tree, drawn on its row

Status: accepted
Date: 2026-12-07

## Context

A Space is one directory under `files/spaces/<id>` (`app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`):
the image it runs, the developer's workspace under `home/jupydroid`, and its scratch under `tmp`.
Nothing on any screen said how big it was. The home's row
(`app/src/main/java/com/jupydroid/app/ui/spaces/SpacesHomeScreen.kt`) drew a name, an id, an age and
Running/Stopped, so the one decision the home exists for — delete a Space that has grown — had no
figure beside it, and a Space whose kernel `pip install`ed a wheel into `pkgs/` looked exactly like
one that had not.

Measured on the tablet (`SM-X216B`) before this decision, with `du` inside the Space's own tree:

| reading | base |
|---|---|
| `du -sk` (allocated Ki-blocks) | 1,105,736 KiB |
| `du -b -s` (apparent bytes, what `st_size` sums) | 1,025,418,659 B |
| regular files | 41,905 |
| time to walk it | ≈1.85 s |

The two differ by the block rounding of forty thousand small files. Which one the row should read
is a real question: a person reads the number as "how much would deleting this free", which the
allocated figure answers better.

The reference with the same shape — one container per directory, proot underneath — weighs its
container and offers the figure in a dialog behind a menu item
(`winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40 app/app/src/main/java/com/winlator/core/FileUtils.java`,
`getSize`/`getSizeAsync`, one callback per regular file, summed by the caller). The six desktop and
single-directory references have no container to weigh: JupyterLab, VS Code, vscode-jupyter,
IntelliJ IDEA and Termux all leave a tree's weight to the operating system's own `du`.

## Decision drivers

- **The figure must not be stale where the decision is made.** A server appends its log, a kernel
  writes its scratch, a `pip install` fills `pkgs/`; a cached number would sit fraudulent beside
  the Delete control.
- **Testable off a device.** The figure is drawn by a ViewModel and a composable, both of which run
  on a desktop JVM in this repository's tests.
- **One rule for every Space**, base included, and no second mechanism beside the first.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `Files.walkFileTree` summing each regular file's `st_size` | apparent bytes, a pure JVM walk, no process, no parsing, testable on a desktop JVM; the same link rule the delete already applies | stat-bound: 41,905 `stat`s ≈1.85 s for base; apparent, not what deleting frees |
| `Os.lstat` summing `st_blocks` | answers "what would deleting free" | needs `android.system.Os`, so no unit test off a device; x2 over the same 41,905 calls |
| toybox `du` as a subprocess | no walk to write | a process per Space per listing, text to parse, and it reports allocated blocks; unavailable where no Space can run |
| `StorageStatsManager` | platform-blessed and fast | per uid, not per directory: it cannot tell two Spaces apart, and this app's Spaces share one uid |

## Decision

A Space's size is the sum of `st_size` over the regular files under its directory, read through one
port, `SpaceSizes.bytesOf(spaceId)` (`app/src/main/java/com/jupydroid/app/domain/port/SpaceSizes.kt`),
and drawn on that Space's home row beside its id and age.

The port is what the home reads, so the walk lives in the adapter and a test that draws a row never
needs a disk. `DiskSpaceSizes` runs `sizeTreeUnlinkingLinks` on the IO dispatcher
(`app/src/main/java/com/jupydroid/app/data/disk/DiskSpaceSizes.kt`), and that walk is
`deleteTreeUnlinkingLinks`'s rule read the other way: without `FOLLOW_LINKS` a link is an entry whose
`isRegularFile` is false, so it is weighed as nothing and never followed — what a delete would leave
alone is what a measure must not charge for.

It is a reading, not state. Nothing stores it: the row asks again when it appears and again after
any act on that Space, because an act is the moment the tree may have moved. A refused read is shown
in the home's own refusal line, in the port's words, and the row keeps no number — a failed
measurement must not read as an empty Space.

## Consequences

- **Apparent bytes, not what deleting frees.** The row answers "how big is this Space", not "what
  would I get back"; block rounding means `du -sk` reads higher than the row for a tree of small
  files. The allocated figure needs `android.system.Os.stat` and a walk no desktop JVM can run, so
  it is a different decision with its own evidence, not a tweak to this one.
- **The walk is not free at 41,905 files.** It runs off the main thread and only when a row appears
  or after an act on that Space; there is no poll, and no subscription keeps it warm.
- **A rename re-weighs the Space it renamed.** The invalidation rule is one rule — an act is the
  moment the tree may have moved — rather than a list of which acts write bytes; the cost is one
  walk of a Space whose figure did not change.
- **No cap on a running Space's scratch, and no Clear-cache verb.** Bounding a live process's
  `tmp/` can delete a file it is writing, and this app's cache is the developer's own home. The
  figure is what makes the workspace visible; what to do about its size is a decision of its own.
- **No per-directory breakdown** (image, workspace, scratch): the total answers the question the row
  is for, and a breakdown is a second surface with nothing on it to decide yet.
- **The number is a snapshot.** A server writing its log while the home is open moves it, by
  megabytes against a gigabyte; it is refreshed on the next act rather than polled.
