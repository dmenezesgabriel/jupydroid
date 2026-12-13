# ADR-0237 — A rootfs is unpacked by four writers over disjoint paths

Status: accepted
Date: 2026-12-12

## Context

A Space's first extraction is the first thing a person waits for: a **New Space** copies the bundled
image into the new directory, and every Space's first Run unpacks the glibc overlay beside it. Both
go through `TarZstdExtractor` (`app/src/main/java/com/jupydroid/app/data/space/TarZstdExtractor.kt`),
which until this ADR decoded on one coroutine and wrote on **one** (`TarEntryWriter`), in archive
order.

[ADR-0079](0079-decode-and-write-the-rootfs-in-one-ordered-pipeline.md) measured the alternative and
declined it: four writers unpacked the same age's image in 9.8 s against 11.9 s for one, and the
fan-out "reverses ADR-0012's decline on correctness" because a hard link is materialised by copying
a file the archive listed earlier. [ADR-0207](0207-an-archives-link-is-created-but-never-written-through.md)
then gave the extraction one guard, `ArchiveContainment`, asked per entry, and said the fan-out
"has to reach for the same guard, not grow a second one".

What the two shipped blobs carry, read off the assets with `scripts/read_rootfs_payload.py` and a
member walk (the counts are members, files, directories and links as the tar lists them):

| blob | compressed | extracted | files | dirs | symlinks | hard links | duplicate paths | members under a link |
|---|---|---|---|---|---|---|---|---|
| `spaces/base/rootfs-arm64-v8a.tzst` | 96,651,867 B | 431,139,706 B | 24,647 | 3,758 | 513 | **0** | **0** | **0** |
| `spaces/gnu/gnu-arm64-v8a.tzst` | 43,056,384 B | 172,722,595 B | 13,949 | 1,616 | 1,072 | **0** | **0** | **0** |

Three facts decide the shape. **`usr` is 99.4 % of the image and `usr/lib` is 96.9 % of that**, so a
partition by top-level directory hands one writer nearly everything and buys nothing. **Neither blob
carries a hard link**, so deferring them costs today's install nothing. And **no member is written
through a link**, which is what makes a link's ordering matter only where a member actually sits
under it.

## Decision drivers

- The stage is the first thing a person waits for, twice: on a create and on the first Run.
- Archive order must survive where it changes the tree: a path listed twice, a hard link's source, a
  member under a link.
- One rule in one place: every writer asks `ArchiveContainment`, and nothing writes around it.
- In-flight memory must not scale with the archive; the heap limit is 256 MB.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep one ordered writer (today) | Simplest; order for free | Leaves every other core idle on `/data`; measured 31,983 ms for the image and 19,853 ms for the overlay |
| Partition by top-level directory | Trivially disjoint | `usr` is 99.4 % of the image: one writer does the work |
| **Dispatch by `hash(destination) % writers`** (adopted) | Same path ⇒ same writer, so a duplicated path keeps archive order; balanced without knowing the archive (21/22/28/29 % of the image's bytes at four writers, 20/18/40/22 % of the overlay's) | Two writers can share a directory; that is safe because no two entries name the same path |
| Dynamically dispatch each entry to the least-loaded writer | Best balance possible | Needs a path→writer map for duplicated paths anyway, and the measurement showed the static split already reaches the device's write bandwidth |
| Defer symlinks to the join, as hard links are | One rule for both links | An entry under a link would be written beside the link rather than through it, and an archive link that leaves the root would stop being refused (ADR-0207) |
| Wait for every symlink before the next entry (a per-archive barrier) | Simple | The image carries 513 links and the overlay 1,072; measured, the overlay paid 14.3 s instead of 9.2 s |
| **Wait only for the links an entry's path passes through** (adopted) | Order where it matters, none where it does not | One list of pending links and a path test per entry |

## Decision

`TarFanOut` (`app/src/main/java/com/jupydroid/app/data/space/TarFanOut.kt`) writes the tree:

- **Four writers, one queue each**, and an entry goes to `hash(destination) % writers` of the path as
  the archive names it, resolved inside the root and normalised - so a path the archive lists twice
  keeps the archive's last word, and no two writers ever write one file.
- **A symlink is applied before any entry written through it.** The decoder dispatches the link to
  its own writer and keeps it pending; an entry whose path passes through it awaits that writer
  before it is dispatched. An entry under an in-root link still lands where the link points, and an
  entry under a link that leaves the root is still refused.
- **An entry's directories exist before it is written, whatever writer owns them.** The link rule
  above waits for a link, not for the directory it points into: `usr/lib2 -> ../usr/lib` is applied
  before the archive states `usr/lib`, so an entry under the link met a missing parent -
  `FileNotFoundException` from `TarDestination.openReplacing` - on whichever run scheduled the two
  writers that way. Each entry now makes every directory on its resolved path itself, following an
  in-root link whose target is not there yet (`TarDestination.ensureDirectoryInside`), so the order
  the writers happen to take cannot lose a write. The shipped blobs carry no member under a link,
  so this is a guarantee rather than a repair of today's payloads: a future archive, or a link the
  decoder reaches first, already holds.
- **A directory entry counts when the extract created the directory.** The count is the archive's
  entries written, so a directory another entry had already made counted as nothing and the number
  changed with the schedule (2 one run, 1 the next). One `CreatedDirectories` is shared by the
  writers and the join, and a directory's claim is recorded *before* the directory is made, so a
  writer that sees it on disk can never see it unrecorded - the count is the same whatever order the
  writers run in, and a directory that was on disk before the extract still counts as nothing.
- **A hard link waits for the join.** Hard links are collected as the archive lists them and applied,
  in that order, once every writer is done - so the source is on disk whichever writer wrote it.
- **The guard is asked per entry, by every writer**: `ArchiveContainment` is unchanged and one
  instance serves each writer's queue.
- **Progress is the decoder's own**, offered through a conflated channel
  (`app/src/main/java/com/jupydroid/app/data/space/TarProgress.kt`) drained by its own coroutine. A
  slow progress callback can no longer stop the decode, and the fraction is monotone because it is
  the decoder's stream position; it now runs slightly ahead of the disk, which a bar does not care
  about.
- **Four, not six**: measured on `SM-X216B`, six writers took 1.5 % off the image and nothing off the
  overlay, because `/data`'s write bandwidth is shared.

Measured on `SM-X216B` (Android 16, SDK 36, `/data` 86 % full) with
`ExtractProbeDeviceTest.whatEachWriterCountCosts`, three rounds over every count with the order
rotated a count per round, medians:

| writers | image (431 MB) | overlay (173 MB) |
|---|---:|---:|
| 1 | 31,983 ms | 19,853 ms |
| 2 | 21,331 ms | 12,431 ms |
| **4** | **17,882 ms** | **9,188 ms** |
| 6 | 17,605 ms | 9,563 ms |

Re-measured after the ordering rules above, on the same tablet
(`ExtractProbeDeviceTest.whatEachWriterCountCosts`; two runs, three rotated rounds over every count
each):

| writers | image run 1 | image run 2 | overlay run 1 | overlay run 2 |
|---|---:|---:|---:|---:|
| 1 | 36,578 ms | 38,360 ms | 21,814 ms | 22,079 ms |
| 2 | 22,216 ms | 22,273 ms | 13,855 ms | 13,573 ms |
| **4** | **17,705 ms** | **18,848 ms** | **11,094 ms** | **10,609 ms** |
| 6 | 18,203 ms | 17,599 ms | 10,577 ms | 10,596 ms |

The day reads slower than the decision's table at every count, serial included (36,578-38,360 ms
against 31,983 ms on the image; 21,814-22,079 ms against 19,853 ms on the overlay), so the ratio and
the four-writer point are what the fix is judged on rather than the absolute second (ADR-0227): four
writers take **2.0x-2.1x** off the image and **2.0x-2.1x** off the overlay, and the shipped count's
own median is 17,705-18,848 ms against the 17,882 ms the decision was made on. The absolute gain over
today's serial is 18,873-19,512 ms on the image and 10,720-11,470 ms on the overlay, no smaller than
the 14,101 ms and 10,665 ms the decision's own table shows.

The app path, on the same tablet: a New Space's create - the image, unpacked into its staging
directory - answered in **12.5 s** (`commands.json` of the flow's run), and the Space's first Run,
which unpacks the overlay and writes its kernelspec and helpers, logged `installing Space space-1` →
`starting jupyter_server for Space space-1` in **11.5 s**.

## Consequences

- **This forbids a barrier per link.** A new archive fact that needs global ordering - a member that
  depends on a link it does not sit under - has to be described here before it ships; the shipped
  payloads have zero such members.
- **This forbids writing a link after the entries under it.** Deferring symlinks the way hard links
  are deferred breaks both ADR-0207 behaviours, so a future reader tempted to "defer all links" has
  the two tests that fail.
- A refusal in any writer cancels the others and surfaces the same `IllegalArgumentException` naming
  the entry, so the Space's start reports what it refused and where.
- What is left of the stage is the device's write bandwidth for 602 MB across the two archives; more
  writers do not buy it, and fewer bytes in the image remains the next lever (ADR-0079's own
  conclusion).
- A hard link whose source the same archive lists *later* now extracts; before, it failed with
  `NoSuchFileException` naming the source, because the writer met the link first.
- A directory entry the archive *names* through an in-root link counts 0 even when the extract made
  the directory: the walk records the link's target, while the entry reads its own name. Both
  shipped blobs carry no member under a link, so no payload meets it today; an archive that does
  needs the count to resolve the entry's own path before it ships.
