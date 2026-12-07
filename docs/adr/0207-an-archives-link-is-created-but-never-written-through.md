# ADR-0207 — An archive's link is created as stated and never written through

Status: accepted
Date: 2026-12-07

## Context

`TarEntryWriter` resolved an entry's own name lexically and checked a **hard** link's target through
that same guard, then created a **symlink** with whatever target the archive stated
(`app/src/main/java/com/jupydroid/app/data/space/TarEntryWriter.kt` before this ADR). An archive
could therefore carry `carrier -> ../../outside` — or `carrier -> /srv/http`, an absolute target,
which the extractor accepts because the guest resolves it inside the Space — followed by
`carrier/payload`. The second name resolves inside the root lexically, and the host, which is what
performs the write, follows the link: `openReplacing` deleted and wrote outside the Space.

The lexical resolve is deliberate and stays: `canonicalFile` resolves the **final** component, and
on a re-extract that component is the loader link into `nativeLibraryDir` — outside the tree by
design, and the very entry the extract means to replace (ADR-0012). So the repair cannot be
"canonicalise every entry".

What the shipped payloads actually carry, read off both blobs with
`scripts/read_rootfs_payload.py`'s stream and counted member by member:

| blob | members | symlinks | absolute targets | relative targets | relative climbing, staying inside | relative leaving | members under any link |
|---|---|---|---|---|---|---|---|
| `spaces/base/rootfs-arm64-v8a.tzst` | 28,916 | 513 | 307 | 206 | 167 | **0** | **0** |
| `spaces/gnu/gnu-arm64-v8a.tzst` | 16,637 | 1,072 | 0 | 1,072 | 300 | **0** | **0** |

Two facts decide the rule. **Absolute targets are legitimate and needed** — 307 `bin/cat ->
/bin/busybox` links are what proot resolves inside the Space. And **no shipped member is written
through a link at all**, on a fresh extract, with the overlay over the base image, or on a
re-extract over the installed tree — so a guard on the *parent chain* costs the payload nothing.

## Decision drivers

- A crafted or corrupted archive must not be able to write outside the Space, on the one path that
  writes 38,594 members.
- The shipped payload must still install: an absolute target is legal, and a relative one that
  climbs but lands inside (`usr/lib/libz.so -> ../../bin/busybox`, 467 of them) is legal.
- One rule in one place: the fan-out a faster install would need (ADR-0079's declined option,
  `GAP-242`) has to reach for the same guard, not grow a second one.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Canonicalise every entry's path | One line | Resolves the final component, so the loader link the image is built with is refused on every re-extract (ADR-0012) |
| Refuse symlinks whose target leaves, and nothing else | Small | Leaves the absolute-target carrier open, which is the shape proot makes legitimate and therefore the shape an archive is most likely to use |
| **Refuse a relative target that leaves the root, and refuse any entry whose parent chain resolves outside it** (adopted) | Closes both carriers; every shipped member passes | Two rules instead of one, and a tree a previous install left can now refuse an entry that used to be written through |
| Sanitise: rewrite an escaping target to a name inside | No refusal at install | Writes a tree the archive did not describe, silently; a later `openReplacing` still follows whatever link is there |
| Retry or log-and-continue past the bad entry | Install completes | An install missing a file is a broken Space that runs; a half tree already has a stamp that reads not-installed |

## Decision

`ArchiveContainment` (`app/src/main/java/com/jupydroid/app/data/space/ArchiveContainment.kt`) owns
where an archive may write, and `TarEntryWriter` asks it for every entry:

- **A name lands inside the root lexically** (`Path.resolve().normalize()`), unchanged, so the
  loader link is still replaceable. A `./` entry is the root itself and writes nothing.
- **The parent chain is canonicalised and must stay inside the root.** The final component is kept
  as named. This is the rule that closes the escape: an entry whose own name resolves inside but
  whose directory the host follows out is refused, whether the archive planted the link or a
  previous install left it.
- **A symlink target is taken as stated when it is absolute** — proot resolves it inside the Space —
  **and resolved against its own directory when it is relative, refused where that lands outside.**
  Climbing is not leaving.
- A hard link's source goes through the same containment, so an archive cannot read a file out of
  the device through a link it planted either.
- A refusal is an `IllegalArgumentException` naming the entry (or the link and its target), the
  resolved path and the root, so the Space's start reports what it refused and where.

`scripts/check_rootfs_payload.py` gains the same rule as a fifth refusal class over the shipped
blobs, read in install order as one tree, so the payload and the guard cannot drift: a release
whose payload would be refused fails before the APK is built.

## Consequences

- Both shipped blobs pass with **0 refusals over 45,553 members**: `python3
  scripts/check_rootfs_payload.py app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst
  app/src/main/assets/spaces/gnu/gnu-arm64-v8a.tzst` prints `ok: 45553 members over 2 blobs, every
  one inside the Space`.
- A Space that a person has put an escaping link into — `home` replaced by a link, say — now fails
  its re-extract with that entry named, rather than having the extract write through the link. That
  is the fail-closed side of the rule, and the only one: nothing else in a re-extract can meet a
  link on its path.
- Reading through an in-Space link is unchanged, and so is reading a link's target from the app's
  own code; this ADR is about what an archive writes.
- A payload that needs a new shape — a member under an absolute link, or a relative target that
  leaves the root — fails the release gate and an install, with the member named. Both would have
  to be described here before they ship.
