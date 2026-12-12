# ADR-0233 — A Space's state is what its processes write outside the image, and a bump keeps it

Status: accepted
Date: 2026-12-12

## Context

[ADR-0125](0125-a-rootfs-upgrade-replaces-bases-image-and-keeps-its-state.md) replaces base's image
when `BUNDLED_ROOTFS_VERSION` moves and keeps "the Space's own state"; [ADR-0231](0231-a-space-owns-its-usr-local-and-apk-restores-what-it-recorded.md)
added `usr/local`. The list in `BaseSpaceInstaller` was `home`, `pkgs`, `.jupydroid` and
`config.json`, plus `usr/local` inside `usr`.

The release sweep of the 30 → 31 bump on `SM-X216B` found an entry missing from it. proot's
`--link2symlink` keeps the bytes behind every faked hard link in `.l2s` at the Space root
(`PROOT_L2S_DIR`, `app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`) and leaves a link to
it where the guest wrote one, so a git repository's object is a link such as
`home/jupydroid/.git/objects/13/e11cd7009… -> ../../../../../.l2s/.l2s.tmp_obj_TA8ina724630`. The
replacement deleted `.l2s` with the old image, every one of those links dangled, and git answered
`fatal: could not parse HEAD`. `pkgs-gnu`, the gnu kernel's own `PYTHONUSERBASE` where a notebook's
`pip` installs ([ADR-0166](0166-a-spaces-kernel-runs-on-a-second-glibc-interpreter-beside-musl.md)),
was outside the list too.

## Decision

The kept set is every top-level entry the shipped image never writes and a process writes on the
user's behalf:

- `home`, `pkgs`, `pkgs-gnu`, `.jupydroid`, `config.json` (the gnu user base is the musl one's peer,
  not the image's), and `usr/local` inside `usr` (ADR-0231);
- `.l2s`, because it holds the bytes of every file a Space's program hard-linked, and home holds
  only the link. Keeping it does not resurrect an old image's paths: the image carries no link into
  the store, only the user's files do.

Not kept, with the reason:

- `run`, `tmp`, `dev-shm` are scratch: `SpaceDirs.ensure` recreates them and each start empties
  `run` and `tmp` anyway.
- `gnu-bin` is derived: `GnuConsoleScriptBridge.sync` rewrites the wrappers from `pkgs-gnu/bin` at
  the next start, and stale wrappers would be worse than none.
- `server-logs` is pruned diagnostics, not work the user made; the app's error log is separate and
  keeps its own record.

The installer's comment and this ADR state the rule, so a future top-level directory is classified
once rather than by whichever file it breaks.

## Consequences

- A git repository, or any tree of hard-linked files, made in a Space's home still reads after a
  bump.
- A notebook's gnu `pip` installs survive; the musl `pkgs` already did.
- Devices that installed the 30 → 31 bump before this fix already lost the store's bytes. Nothing
  restores them, and no start-time scan is added: finding the dangling links would walk home for
  files that cannot be repaired, while the program that owns them reports the failure itself (a
  `git log` reads `fatal: could not parse HEAD`). The fix prevents the next loss.
- `clearImage` still deletes everything else, so the image a Space runs is still the APK's.

## Evidence

`BaseSpaceInstallerTest.install_keepsTheHardLinkStoreSoALinkInHomeStillResolves` and
`install_keepsTheGnuInterpretersUserBase` fail before the change and pass after; the tablet demo
installs a build of the same tree one version higher over a Space whose home holds a committed git
repository, and reads the repository back.
