# ADR-0238 — The gnu payload is one shared, read-only layer beside the Spaces

Status: accepted
Date: 2026-12-27

## Context

Every Space extracted a private copy of the glibc CPython payload (ADR-0166): 172,722,595 B over
13,949 files, about 210 MB of disk blocks, and an 11.5 s overlay extract on each Space's first Run
(ADR-0237). A device with ten Spaces therefore paid that payload ten times.

The payload is the same bytes in every Space and nothing a Space writes belongs there: packages
install into `pkgs-gnu`, and the one per-Space file the app puts in the payload's tree is
`opt/gnu/python/pip.conf` (ADR-0166, `SpacePipConfig`'s gnu peer). The prototype measured a
device-shared copy with three proot binds: a Space's `du -sk` fell from 1,134,823 to 924,256 KB
with the shared store 210,592 KB once, and `python3.12`, pip and imports ran unchanged.

ADR-0073 requires that a Space's system packages never leak into another Space, so a writable
shared bind is not enough. A read-only mode on the store is not enough either under the app's
`-0` fake root: `fake_id0` lets a guest `chmod` an app-owned file, and the app owns the store, so
a Space could make the store writable, edit a module and every other Space would read it. The
bind has to be refused at the tracer, where both path and file-descriptor operations are visible.

## Decision drivers

- Each additional Space must stop paying the 172.7 MB copy and the 11.5 s overlay extract.
- ADR-0073's isolation stays real: no write, delete, chmod or other mutation through the shared
  layer may reach the bytes another Space reads.
- A Space's own `pip.conf` stays editable, and an existing Space keeps a pip.conf edit through the
  migration.
- A Space from before this change keeps its own state, frees its local payload, and neither the
  shared store nor another Space is touched by deleting a Space.
- A Space's guest sees the same paths, files and `sys.prefix` as before: no symlink forest or
  visible backing-store path.

## Decision

**The gnu payload is extracted once into `spaces/.gnu` (`SpaceGnuStore`), and every Space binds it
read-only over empty placeholder entries.**

- `SpaceGnuImageInstaller.ensureInstalled` extracts the archive into a staging directory and
  renames `spaces/.gnu` into place once per `BUNDLED_GNU_VERSION`, under a process-wide lock so
  two starts cannot extract twice. The store carries the version stamp and the interpreter.
- Each Space keeps `opt/gnu/python/pip.conf` (empty), `usr/lib/aarch64-linux-gnu` (empty) and
  `lib/ld-linux-aarch64.so.1` (empty) as placeholders for the binds. `ProotCommand` adds the three
  `-b` binds from the store over them to every Space process.
- `GnuPipConfig` writes the Space's own `.jupydroid/gnu-pip.conf`, inside the Space state so a base
  image replacement keeps it, and `ProotCommand` binds it over `/opt/gnu/python/pip.conf`. That is
  the one mutation path inside the payload tree that stays the Space's own, and a Space from before
  the store has its edited `opt/gnu/python/pip.conf` copied there before migration.
- A Space from before the store is migrated on its next start: its local payload paths are
  deleted and replaced by the placeholders, and `.jupydroid/gnu-version` is stamped. The local
  payload is never adopted as the shared store, because one Space's edits must not become every
  Space's bytes; the first start after the change pays the store's one extract.
- `ProotCommand.environment` names the canonical store path in `PROOT_RO_PATHS`, and a
  proot-distro sibling launch carries the same variable because `GuestPreloadPolicy` binds its shims
  from the shared store. The new proot patch `tools/proot/patches/readonly-host-roots.patch` parses
  it once and, after path translation and before any extension's enter-end callback, cancels with
  `EROFS` every mutating syscall whose translated path, file descriptor or `/proc/<pid>/fd/<n>`
  target lies under a named root. The list covers opens for write/create/truncate,
  unlink/rmdir/mkdir/mknod, rename, link, symlink, chmod/chown/truncate/utimensat/xattr and the
  fd-only mutators. A write therefore fails cleanly instead of leaking.
- The shared store is a dot-prefixed sibling under `spaces/`, so `DiskSpaceRepository`'s scan and
  `SpaceHomeBackupScope` ignore it, and deleting one Space deletes only its own directory.

## Consequences

- Every Space after the first pays no gnu payload extract and carries no gnu payload bytes; a
  migrated existing Space frees its 172.7 MB local payload. A Space's size row (ADR-0204) measures
  its own directory, so a Space now reads about 172 MB smaller while the shared store is not
  attributed to any one Space.
- One Space's first start per device per payload version pays the extract once; a store version
  bump (`BUNDLED_GNU_VERSION`) replaces the store once and every Space picks it up.
- Writes to `/opt/gnu`, including `pip --target /opt/gnu`, `chmod`, `rm` and bytecode creation,
  fail with `EROFS`; normal pip installs already target `pkgs` and `pkgs-gnu` and are unaffected.
  Python ignores an unwritable `__pycache__` as it does on any read-only install.
- `proot` ships one more project patch and `SOURCE_OFFER.md` names it; the patch's corresponding
  source is in `tools/proot/patches/` beside the others.
- A Space's `pip.conf` remains editable at the same guest path `/opt/gnu/python/pip.conf`; its
  host-side copy moved to `.jupydroid/gnu-pip.conf`.
