# JD-163 — An update keeps what a Space's user installed

Milestone: `M13.5` · State: open · Depends on: — · Closes: —

## Outcome

A build that bumps the bundled rootfs replaces a Space's image without taking the software its user
installed: `opencode` and `claude-agent-acp` still answer, an `npm -g` package still runs, and a
package the user added with `apk` is back, all with no action from the user beyond having a network.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The first start after an update runs the apk restore as a background step and never blocks the server from starting; what it still owes is listed where the installs are (`SpaceSettingsDialog`'s Harnesses and Shells sections), because Settings opens only on a stopped Space (`PendingRestoreLine`) |
| Empty (with actionable CTA) | A harness whose files survived but whose runtime is not back yet reads as absent in its section, whose existing Install action is the recovery once the network returns |
| Error (cause + recovery / retry) | A restore that failed (offline, a name the repository no longer carries) leaves that name's pending record in place, says so in the Space's log, and retries on the next start; the section shows the executable's real presence |
| Success | After the update and the restore, `command -v opencode` and `command -v claude-agent-acp` answer, and the Chat's persona check passes with no reinstall |
| Persisted after kill & relaunch | The pending record and the restored packages survive a force-stop; a restart does not re-add a package the record already marked done |
| Layouts & accessibility | Nothing new on screen beyond the existing section rows; the status line uses the existing label style, TalkBack reads it as text, no new target |
| Paired follow-up | — |

## Demo

On the arm64 tablet (`SM-X216B`), because a Chat runs an agent and a cell runs a kernel:

1. Install a build whose base stamp is older than the bundled version (today: any release at stamp
   30), open its Space, and from Space Settings install both Chat harnesses; also `apk add` a small
   package the image does not ship (`jq` - not `tree`, whose busybox applet the image already
   carries at `usr/bin/tree`) in the Space's terminal and record `jq --version`.
2. Install the new APK over it (`adb install -r`), launch, and let the Space start.
3. Without touching Space Settings or the terminal, read `opencode --version` in the Space's terminal,
   `command -v claude-agent-acp` and `jq --version`, then open Chat and ask it to count to 40; the
   answer lands in the Chat and the persona check does not report an uninstalled harness.
4. Kill and relaunch: the same three answers, and nothing is re-added a second time.

Evidence into the local `evidence/` directory (screenshots, UI dumps, `maestro.log`, `logcat`), never
committed.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT (no image of its own) | — | An extension is a pip/npm install into the host environment, and the host owns updates; there is no image swap to lose it across |
| `vscode` | ABSENT (no image of its own) | — | Extensions live in the user profile and survive the product's own updates by being outside the install |
| `vscode-jupyter` | ABSENT | — | Same as `vscode`: environments are the user's, the editor is updated separately |
| `intellij-community` | ABSENT (no image of its own) | — | Plugins live in the user's config directory |
| `termux-app` | PARTIAL | `app/src/main/java/com/termux/app/TermuxInstaller.java` (`isInstalled`, `installBootstrapIfNeeded`) | Never replaces an installed bootstrap at all; an update does not touch it |
| `winlator` | FULL | `app/app/src/main/java/com/winlator/xenvironment/RootFSInstaller.java` (`clearRootDir`, `clearOptDir`) | Re-extracts on a version bump, keeping `home` and `opt`, and inside `opt` everything but `installed-wine` |
| `omalauncher` | FULL, by the other route | `app/src/main/kotlin/dev/omalauncher/linux/Bootstrap.kt`, `upgrade/StepJournal.kt`, `upgrade/ManagedFiles.kt` | Never replaces the rootfs; updates are idempotent steps recorded by id, and launcher-written files tracked `Owned`/`Seeded` by hash |
| the shipped rootfs | — | `etc/apk/world`, `lib/apk/db/installed`; no file under `usr/local/` | The image names its packages in apk's world and owns nothing in the FHS's local hierarchy |

**Count:** 3 of 8 address it, by two different mechanisms: keep a directory back (winlator), keep the
whole tree and step forward (omalauncher, termux). A desktop IDE does not face it because it never
ships the operating system.

## Implementation inventory

### `winlator@fb66541`

| Concern | Files |
|---|---|
| Domain model | `RootFSInstaller.java` — a version stamp (`rfs_version`) and a keep-list |
| Port / protocol | none; the installer is the whole mechanism |
| Adapter | `RootFSInstaller.java` `clearRootDir`, `clearOptDir` |
| UI entry point | `XServerDisplayActivity` starts the install (not read for this item) |
| Persisted state | the stamp and the kept directories |
| Empty / error / loading states | a preloader dialog around the extract |
| Edge cases it handles | a partial clear of the kept directory: only `installed-wine` survives in `opt` |

### `omalauncher@6b30eec9`

| Concern | Files |
|---|---|
| Domain model | `linux/Bootstrap.kt` — ordered steps; `upgrade/ManagedFiles.kt` — `Owned` and `Seeded` policies |
| Port / protocol | none; the launcher writes files itself |
| Adapter | `upgrade/StepJournal.kt` (a step's id recorded once it succeeds), `upgrade/ManagedFiles.kt` (hash per written file) |
| UI entry point | settings › linux (progress and failures) |
| Persisted state | `files/rootfs-steps.json`, `files/launcher-managed.json`, `files/managed.json` |
| Empty / error / loading states | a step that fails stays pending and retries on the next start |
| Edge cases it handles | a changed step gets a new id, so an existing install runs the new one |

### the shipped rootfs

| Concern | Files |
|---|---|
| Domain model | `etc/apk/world` (explicit packages), `lib/apk/db/installed` (52 records) |
| Persisted state | the two files above are apk's own record of what is installed and what was asked for |
| Edge cases | the image carries only four empty directories under `usr/local/` — measured with `tar --zstd -tf app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst \| grep '^usr/local'` |

**Where the references disagree:** winlator keeps a directory and deletes the rest of the image; omalauncher
never deletes. That disagreement is the decision this item has to make, and ADR-0231 makes it.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| What survives the swap | winlator → a keep-list of directories; omalauncher → everything, no swap | A keep-list leaves stale image files possible; no swap makes every bump a step list | `/usr/local` is kept, and a build gate refuses any image file there, so the keep-list cannot go stale |
| Package records | apk → `etc/apk/world`; omalauncher → a journal of step ids | apk's record needs the network to restore; a journal is ours to maintain | apk's own world is the record; the journal only remembers which bump it was restored for |
| Re-running install scripts | — (none of the references) | No new state, but a 195 MB download per bump and Chat broken until it finishes | Rejected: it repairs the symptom after the loss |

ADR-0231 carries the decision and the measurements.

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The image's own files are replaced | `app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt`, `replaceImage` | `winlator@fb66541 .../RootFSInstaller.java` | complete |
| A directory for the user's installs survives | `SPACE_STATE` holds `home`, `pkgs`, `.jupydroid`, `config.json` only | `winlator@fb66541 .../RootFSInstaller.java:95-111` | absent |
| Packages the user added are restored | nothing | apk's `etc/apk/world` | absent |
| A restore that failed is retried and visible | nothing | `omalauncher@6b30eec9 upgrade/StepJournal.kt` | absent |
| The harnesses are probed rather than assumed | `CatalogPresence` probe behind Space Settings (`app/src/main/java/com/jupydroid/app/domain/model/CatalogEntry.kt`) | — | complete |

## Deviations

- **T5 was written on an assumption that did not hold.** It said the rows already read the probe,
  which they do, and that a failed restore was therefore not reported as installed - which was false
  for the one harness a bump actually breaks. `claude-agent-acp` is presence-only to its persona
  (`shutil.which`), so a `--version` that exited `127` because `node` was gone still read *Installed*.
  The verdict, not the row, was the defect: a run the shell could not start now reads as absent
  (`app/src/main/java/com/jupydroid/app/domain/model/CatalogEntryProbe.kt`), measured through the
  real shell by `CatalogProbeDeviceTest` rather than assumed from POSIX.
- **T5's Loading state cannot be a progress line.** Settings opens only on a stopped Space
  (`SpacesViewModel.openSpaceSettings`) and the shell it prepares passes no restore scope, so a
  restore in flight is never on screen. What the sections draw instead is the durable half: the
  packages the update still owes, read from the Space's own record.
- The record is taken right before the delete, by the installer, not by a step journal. omalauncher
  can afford a journal because its rootfs is never replaced; our swap invalidates any record of a
  file's presence, so the only trustworthy record of an apk package is apk's own world file, read while
  it still exists.
- The restore does not try to recompile a program the user built against the old image's libc. It stays
  in `/usr/local`; across an Alpine major bump it may need reinstalling, which the person does.

## Open decisions

- **Where the restore runs.** `SpaceShell` already runs a bounded script under proot for a stopped
  Space (`app/src/main/java/com/jupydroid/app/domain/port/SpaceShell.kt`), and
  `AndroidSpaceStartInstall.kt`'s `ensureProotDistro` shows the start-time shape (bounded, log-not-fail).
  The PRD proposes the same shape: the first start after a swap runs the restore in the background,
  bounded, through `boundedShellOutcome`.
- **How the demo produces the bump reproducibly.** The demo needs a build whose `BUNDLED_ROOTFS_VERSION`
  is newer than the installed one, with the payload unchanged (the rule changes no shipped byte). The
  driver builds the tree first, edits the constant in place, builds again, and puts the file back from a
  trap - so the result is one command and the tree ends where it started. A copy of the tree was
  rejected: a fresh worktree has no staged rootfs payload (it is gitignored) and pays a cold build,
  where the in-place edit rebuilds one file and the stamp transition on the device proves the second
  artifact really carried it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | nothing new: the delta is a list of package names, held by the installer |
| `domain/port` | nothing new: `ProcessOutcome` already carries a bounded run's status and output |
| `data/<mechanism>` | `BaseSpaceInstaller.kt` (keep `usr/local`, record the world, write the pending delta), `ApkWorldRecord` (the record and the swap's bookkeeping) and `ApkWorldRestore` (one `apk add` per name) beside it |
| `data/fake` | none new; `FakeSpaceShell` already exists |
| `ui/<screen>` | `PendingRestoreViewModel` + `PendingRestoreLine` (the update's outstanding names, drawn once above both sections), and `SpaceSettingsDialog`'s Harnesses and Shells rows, which already read the probe |
| `di/AppContainer` | `AndroidSpaceStartInstall.installOnStartOf` gains the restore call, on the server's watch scope |
| unit tests | `BaseSpaceInstallerTest`, `ApkWorldRecordTest`, `ApkWorldRestoreTest`, `CatalogEntryProbeTest`, `PendingRestoreViewModelTest`, `scripts/check_rootfs_payload_test.py` |
| instrumented tests | `ApkWorldRestoreDeviceTest` (the restore through the real shell), `CatalogProbeDeviceTest` (the verdict on a file the shell cannot run), `SpaceSettingsDialogRestorePendingTest` |
| `.maestro/` flow + `scripts/` driver | `.maestro/update-keeps-what-was-installed-*.yaml`, `scripts/update-keeps-what-was-installed-driver.sh` |

## Tasks

- [x] T1 — the installer keeps `usr/local` inside `usr`, red first: a version bump keeps
      `usr/local/bin/opencode` and `usr/local/lib/node_modules/...`, replaces a stale image file, and
      still drops the old image's `tornado-6.5.7.dist-info`.
- [x] T2 — the image cannot ship into `usr/local`: a sixth class in `scripts/check_rootfs_payload.py`
      refuses any file or link under it, red first in `check_rootfs_payload_test.py`.
- [x] T3 — the installer records `etc/apk/world` before the delete and writes the delta against the new
      image's world as a pending record under `.jupydroid/`; unit tests cover the delta and the record.
- [x] T4 — the first start after a swap launches the restore on the application scope, never on the
      server's path, runs one `apk add` per recorded name through the bounded shell, prunes a name
      only once apk exited 0, and retries the rest; `ApkWorldRestoreTest` on a fake run, and
      `ApkWorldRestoreDeviceTest` re-adding a package through the real shell.
- [x] T5 — the post-update state is visible and truthful: a harness whose files survived but whose
      interpreter did not reads as absent (the shell's own `126`/`127` for a failed `execve`), so
      Install is its recovery, and the sections draw one line naming the packages the update still
      owes, read out of the Space's own `.jupydroid/apk-restore-pending` when they are not empty.
- [x] T6 — the demo driver and the Maestro flows, with the bump produced by the driver itself.

## Out of scope

- A package installed into the image's own `usr/lib/python3.12/site-packages` by an explicit
  `pip install --break-system-packages` against the system interpreter. Every route the Space teaches
  installs into a base that survives (`pkgs/`, `/pkgs-gnu`, a project venv), and no shipped surface
  writes there; ADR-0231 records the exclusion.
- A user's edited configuration under `/etc`. It is the image's, and the update's purpose is the
  image's own version.
- `/opt`: the image owns it and nothing installs there today. Winlator keeps its `/opt` because its
  Wine build lives there; ours would be a directory kept for software nobody installs.
