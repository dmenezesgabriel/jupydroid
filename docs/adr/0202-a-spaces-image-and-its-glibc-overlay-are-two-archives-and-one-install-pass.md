# ADR-0202 — A Space's image and its glibc overlay are two archives and one install pass

Status: accepted
Date: 2026-12-06

## Context

The audit of the shipped artifact recorded its weight and asked, among the repairs, for **one rootfs
delivery per Space** (`GAP-223`). The release ships two payload archives instead: the Alpine/musl
image a Space's rootfs is extracted from, and the glibc CPython a Space's kernel runs on
([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)), which is
extracted over a Space that keeps its image.

Measured off the two blobs the APK carries, with `scripts/read_rootfs_payload.py`:

| | archive B | extracted B | files |
|---|---|---|---|
| the image | 96,694,984 | 431,121,365 | 24,645 |
| the glibc overlay | 43,071,809 | 172,722,595 | 13,949 |
| both, what ships | **139,766,793** | **603,843,960** | 38,594 |
| merged into one archive | **139,614,534** | ~603,843,960 | |

The merged figure is the two decompressed streams re-compressed as one at the level the build uses
(`zstd -19 -T4`):

```
zstd -dc app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst \
        app/src/main/assets/spaces/gnu/gnu-arm64-v8a.tzst | zstd -19 -T4 -c | wc -c
139614534
```

Merging saves **152,259 B — 0.11 % of the pair, 0.10 % of the 148,237,890 B APK**. The two
archives share no member path, so there is nothing across them for the compressor to find.

What a merge would cost is in the update semantics, because the two archives are not two halves of
one tree:

- The image is versioned and replaced whole: everything but `home`, `pkgs`, `.jupydroid` and the
  Space's config is deleted before the extract (`BaseSpaceInstaller.replaceImage` in
  `app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt`), so a program installed
  into the rootfs is installed again, as after a restore
  ([ADR-0107](0107-what-the-user-made-survives-a-reinstall-through-a-filtered-auto-backup.md)).
- The overlay is extracted over a Space that keeps its image and never replaces it
  (`SpaceGnuImageInstaller.ensureInstalled`), and only its own paths are cleared on a bump.
- A user Space's image is **never** re-extracted: `SpaceImageInstaller.extractIfAbsent` fills it
  only where a restore left none, because a Space's `apk add`s are its own
  ([ADR-0073](0073-a-space-owns-its-rootfs-and-runs-under-proot.md)) — while the overlay is
  version-bumped for every Space.

One archive therefore forces one of two losses: a bump of the glibc CPython rewrites the whole
rootfs — 603.8 MB written where an overlay bump today writes 172.7 MB — and, for the base Space,
deletes `/usr`; or the extract is filtered to the overlay's members, which still decompresses all
139.6 MB to reach them, because zstd is a stream and not an index.

The current pair is already one delivery in the sense a person experiences: one start installs both,
before the Space's server exists (`installOnStartOf` in `AndroidSpaceStartInstall.kt`). And what a
base replace does to a Space holding `/opt/gnu` is correct and pinned: the replace deletes the
overlay's paths with the rest of the image, the surviving `.jupydroid/gnu-version` stamp cannot make
the overlay skip because `SpaceGnuImageInstaller.isInstalled` also requires the interpreter's file,
and the overlay is re-extracted on the same start
(`BaseSpaceInstallerTest.install_leavesNothingOfTheOldImageWhenTheBundledVersionIsNewer`,
`SpaceGnuImageInstallerTest.ensureInstalled_reExtractsWhenTheInterpreterIsMissing`).

## Decision drivers

- The bytes an update writes, for both kinds of Space: the base Space and a Space a person made.
- Never re-extracting a user Space's image to gain an overlay ([ADR-0073](0073-a-space-owns-its-rootfs-and-runs-under-proot.md)), and never re-extracting a Space's image to gain a second interpreter ([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)).
- One place that states the payload contract, and fails a release that breaks it, rather than prose
  a release can drift from.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Merge the image and the overlay into one archive | one file, one stamp | saves 152,259 B; makes every glibc bump write 603.8 MB instead of 172.7 MB and, on the base Space, wipe the `apk add`s; breaks [ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)'s "never by re-extracting", or needs a member filter that still decompresses the whole archive |
| Two archives, one install pass (adopted) | each update writes only what changed; each Space gains both in one start; 0.11 % larger than a merge | two files to stage, and a payload set a gate has to hold |
| Drop the glibc overlay | smallest payload | loses every `manylinux` wheel, which is the whole reason the second interpreter exists; refused by [ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md) |
| Download the overlay on first use | the APK carries only the image | needs network on a Space's first start; owns its own item if the payload still measures too large |

## Decision

**A Space's payload is its image and its glibc overlay, two archives installed in one pass when the
Space starts; a release carries exactly those two, one each for the ABI a Space runs, and
`scripts/check_shipped_apk.py` refuses any other payload set.**

The measurement is why: merging buys 0.11 % and costs 3.5× the write on a glibc update, and the two
archives are two update semantics that ADR-0073 and ADR-0166 already depend on. "One delivery" is
the start that installs both, not the file count.

## Consequences

- **152,259 B are knowingly forgone.** The pair is 0.11 % larger than a merge would be, and the APK
  with it; there is no second extract, no second stamp and no second user-visible step today.
- **A glibc bump costs 43,071,809 B read / 172,722,595 B written per Space**, and a base bump
  139.8 MB / 603.8 MB, because the base replace deletes the overlay and the same start re-extracts
  it. Preserving the overlay's paths across a base replace would cut a base bump by about 29 %, and
  it is a behaviour change with its own demo rather than part of this decision.
- **The payload set is now an artifact assertion**, in `release.yml`'s APK job and on the APK a
  release sweep pulls off the device: a third payload (another ABI's, a duplicate, a stale copy) or
  a missing half fails the release, naming the entry and the two paths expected.
- What a future reader will be tempted to "fix" is the second archive. The numbers above are the
  answer: the compressor finds nothing across them, the update semantics do not merge, and a Space
  that already has its image must be able to gain the overlay without losing what it installed.
