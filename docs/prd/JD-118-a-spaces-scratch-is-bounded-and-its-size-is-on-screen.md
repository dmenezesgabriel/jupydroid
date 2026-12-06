# JD-118 — A Space's scratch is emptied at each start and its size is on the home row

Milestone: `M13` · State: in-progress · Depends on: — · Closes: `GAP-225`, `GAP-147`

## Outcome

A Space no longer keeps a dead run's scratch, and its home row says how big it is, so a person can
see what a Space costs and delete one that has grown.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | The row is drawn at once with its name, id, age and Running/Stopped; the size appears on the same line when the walk lands (about 2 s for base on the tablet) and nothing spins, because the walk is background work and the row is usable without it. |
| Empty (with actionable CTA) | A Space with an empty tree reads the formatter's zero (`0 B`). Base always carries its image, so a device lists base even when every user Space is gone, and the `+` still makes one. |
| Error (cause + recovery / retry) | A refused size read is shown in the home's refusal line in the port's words, and the row draws no size; any act on the row, or reopening the home, reads it again. The scratch clear can fail a start, and its message names the entry still there — that is the existing `run/` behaviour, not a new one. |
| Success | The row reads `base · 4d ago · 1.0 GB`, where the number is the sum of the apparent sizes of the Space's regular files. A start leaves `tmp/` holding only what that run wrote. |
| Persisted after kill & relaunch | Sizes are re-read at launch; nothing is stored, because a size is a reading and not state. After a relaunch the scratch is still empty until the next start writes to it. |
| Layouts & accessibility | Appended to the existing id-and-age line, so the row keeps three lines and the status word stays last: phone (one pane) 320 dp and tablet (two panes); light and dark use the id line's `onSurfaceVariant`; the row's merged semantics announce `Thesis, space-1 · 4d ago · 1.0 GB, Stopped`; no new touch target. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | — |

## Demo

A numbered script a human runs from a cold start, on the arm64 tablet (`SM-X216B`). Every step is
an `adb`/Maestro step with a screenshot and a UI dump; `run-as` reads the disk beside it.

1. Install the debug build, `adb shell am force-stop com.jupydroid.app`, then launch: the home lists
   base with its size on its id line.
2. Seed `files/spaces/base/tmp/scratch-marker` through `run-as`, force-stop, launch, and tap **Run
   Base (base)**; wait for **Stop Base (base)** to be drawn.
3. Read the disk: the marker is gone, `tmp/` holds only entries this run wrote, and the row still
   reads its size.
4. Tap **Stop Base (base)** and read `tmp/` again: nothing from before the start is back.
5. Repeat steps 2–4 three times: each start returns `tmp/` to the size a start leaves, rather than
   growing by a set of `proot-*` directories per cycle.
6. Kill and relaunch — the row still says the size, and the scratch is not re-created by the launch.

The item is not `shipped` until this has been run on that device, with screenshots, UI dumps and
`maestro.log` captured locally under `evidence/<flow-name>/` (never committed,
[ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)) and every demo
step's observed result recorded in the commit body.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | A server in a directory it does not own; its `du`-shaped knowledge is the OS's, and the file browser lists names and times, never sizes. |
| `vscode` | ABSENT | — | Profiles and workspaces have storage but no size readout; `formatBytes` exists only for update and network progress. |
| `vscode-jupyter` | ABSENT | — | Kernel specs are listed and removed by name, never weighed. |
| `intellij-community` | ABSENT | — | Caches are invalidated by hand; `StringUtil.formatFileSize` is download progress, not stored size. |
| `termux-app` | ABSENT | — | The shell has `du`; the app has no surface for a container's size and no scratch of its own. |
| `winlator` | FULL | `app/app/src/main/java/com/winlator/ContainersFragment.java:174` (the menu item), `contentdialog/StorageInfoDialog.java` | A dialog over drive_c, the container's cache and the global cache, with a used-storage percentage and a **Clear cache** button; the scratch (`files/tmp` and the rootfs's `/tmp`) is emptied at every start. |
| the shipped rootfs | ABSENT | — | Nothing in it measures a tree; a start prunes only a dead `jpserver-<pid>.json`. |

**Count:** 1 of 7 implement this. A tablet is not a desktop and none of the six desktop or
single-directory products has a container to weigh — but Winlator is the same shape as this app (a
container per directory, proot under the hood) and does both halves, which is enough evidence that
the mechanism exists on this stack, not that a surface is expected.

## Implementation inventory

### winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40

| Concern | Files |
|---|---|
| Domain model | `app/app/src/main/java/com/winlator/container/Container.java` — a container is a directory under `files/imagefs`, its `getRootDir()` the tree that is weighed |
| Port / protocol | none: the dialog reads the disk directly |
| Adapter | `app/app/src/main/java/com/winlator/core/FileUtils.java:321-349` — `getSizeAsync` on a single-thread executor, `getSize` walking a `Stack<File>`, one callback per regular file |
| UI entry point | `app/app/src/main/java/com/winlator/ContainersFragment.java:174` opens `StorageInfoDialog(activity, container)` from the container's popup |
| Persisted state | none; the dialog recomputes on every open |
| Empty / error / loading states | Starts at `0`, updates the three figures at most every 30 ms with a circular progress indicator, and a percentage of internal storage; no explicit refusal path |
| Accessibility specifics | Three labelled `TextView`s per figure (`container_storage_info_dialog.xml`), big and bold; no content descriptions of its own |
| Edge cases it handles | A null or unreadable directory is skipped (`files == null` → `continue`); the global cache is counted in the same "cache" figure as the container's |

Scratch, same reference:

| Concern | Files |
|---|---|
| What is cleared | `XEnvironment.startEnvironmentComponents` calls `FileUtils.clear(getTmpDir())` (`xenvironment/XEnvironment.java:46-58`); `XServerDisplayActivity.java:490` clears `rootFS.getTmpDir()` at launch |
| Which primitive | `core/FileUtils.java`'s `clear`, recursive over the directory and keeping the directory itself |
| When | at the start of the environment's components, before they run; the rootfs's `/tmp` at the activity's launch |

**Where two references disagree:** none do — the six without a surface have no container to weigh,
which is an absence rather than a different answer. On scratch, only Winlator owns a writable
directory of its own; the desktop references delegate `/tmp` to the OS, so there is no second
mechanism to weigh against clearing at the start.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| When the scratch is emptied | winlator → at every start; no reference → a size cap while a Space runs | A start is the one moment no process of that Space is alive, so deleting everything there is safe; a cap on a live process's scratch can delete a file it is writing | At the start, widening `prepareWritableDirs`' existing clear to `tmp/`. It is the same moment the reference picks and the same call site that already empties `run/`. |
| Which deletion primitive | ours in `run/` → `Files.delete` per entry (`deleteTreeUnlinkingLinks`); a `File.deleteRecursively()` fold elsewhere in the app's history | `deleteRecursively` answers `delete() \|\| !exists()`, which on Android is false for a socket or FIFO it did not remove — measured by `SpaceRunClearDeviceTest` | `deleteTreeUnlinkingLinks`, the primitive `run/` already uses, so the two directories cannot disagree about what "cleared" means. |
| How a Space's size is read | winlator → a walk summing `File.length()`; Android → `StorageStatsManager` (per uid, not per directory); `Os.lstat` → allocated blocks; toybox `du` → a subprocess and text to parse | A walk is stat-bound (41,900 regular files, 1.85 s on the tablet for base) but needs no process, no parsing and no platform API, so it is testable on a desktop JVM | A `Files.walkFileTree` walk summing regular files' apparent sizes, skipping links. The adapter is ten lines; the walk is one testable function beside the deletion one. |
| Where the size is drawn | winlator → a dialog behind a menu item; ours → nothing | A dialog costs a tap and hides the number until asked; a row line is always there for the Run/Delete decision the home exists for | Appended to the row's id-and-age line: no new line, no new control, and the status word stays last as the row already says it must. |
| How bytes are phrased | winlator → its own `formatBytes` up to TB; ours → `byteSizeText` in `ui/settings`, KB and MB only | Two formatters would drift; a Space is measured in GB | Extend the existing one to GB and TB and move it to `ui/`, one home, binary units and root locale as it already documents. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Scratch cleared at a start | `SpaceDirs.clearRuntime` empties `run/` only (`app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt:109`), called by `prepareWritableDirs` (`JupyterServerLauncher.kt:251`); `tmp/` is `TMPDIR` (`SpaceRuntime.kt:92`) and the SIGSYS log's home (`SpaceRuntime.kt:161`) | `winlator@fb66541 xenvironment/XEnvironment.java:56`, `XServerDisplayActivity.java:490` | **absent** — 27 entries and 22 stale `proot-*` directories on the tablet today; the audit's earlier install had reached 163.4 MB |
| A Space's size read | absent | `winlator@fb66541 core/FileUtils.java:321-349` | **absent** |
| A surface for it | absent | `winlator@fb66541 contentdialog/StorageInfoDialog.java` | **absent** |
| Byte phrasing | `byteSizeText` in `ui/settings/ByteSizeText.kt`, KB/MB only | `winlator@fb66541 core/StringUtils.java:102-112` | **present and partial** — no GB for a tree this size |

Ours is absent on both halves, and the formatter is partial.

## Deviations

- **Apparent bytes, not allocated blocks.** The row sums `st_size`, which is what `File.length()`
  reports and what Winlator's walk reports; `du -sk` reads 1,105,736 KiB and `du -b -s` 1,025,418,659 B
  for base today, and they measure different things. A user reads the row as "how much would deleting
  this free", which the allocated figure answers better, but that needs `st_blocks` through
  `android.system.Os.stat` and a walk no desktop JVM test can run. The difference is stated beside
  the demo, not hidden.
- **The workspace is not cleared.** `~/.cache`, `~/.npm` and the developer's files live in
  `home/jupydroid`; only the app-owned scratch is emptied. The size line is what makes the workspace
  visible, and deleting it is the developer's act.
- **No cap while a Space runs.** Bounding a live process's scratch is a policy no reference makes and
  can delete a file in use. If a long single session grows `tmp/` past comfort, that is a `JD-NNN` of
  its own with a mechanism that knows which files are safe.
- **A snapshot, not a live figure.** The size is read when the row appears and again after an act on
  that Space; a server writing logs while the home is open moves the number by megabytes against a
  gigabyte, so it is refreshed on the next act rather than polled.
- **No Clear-cache verb.** Winlator offers one for a cache directory it owns; our cache is the
  developer's home, which this item does not touch.

## Open decisions

None left. The two the plan carried are settled above: the size goes on the id-and-age line, and the
two decisions (scratch, size) become two ADRs, each with the task that establishes it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | none: a size is a reading, and a byte count is `SpaceSizes.bytesOf`'s own unit |
| `domain/port` | `app/src/main/java/com/jupydroid/app/domain/port/SpaceSizes.kt` — `suspend fun bytesOf(spaceId: String): Long` |
| `data/<mechanism>` | `data/space/SpaceDirs.kt` (clear), `data/space/JupyterServerLauncher.kt` (the start), `data/disk/DiskSpaceSizes.kt`, `data/disk/LinkSafeTreeSize.kt` |
| `data/fake` | `app/src/main/java/com/jupydroid/app/data/fake/FakeSpaceSizes.kt` |
| `ui/<screen>` | `ui/spaces/SpacesViewModel.kt` (state and reads), `ui/spaces/SpacesHomeScreen.kt` (the row), `ui/ByteSizeText.kt` (moved from `ui/settings`) |
| `di/AppContainer` | `AppContainer.spaceSizes`, wired in `JupydroidApplication.containerFor` and passed by `WorkspaceDestinations.SpacesHomeDestination` |
| unit tests | `SpaceDirsTest`, `JupyterServerLauncherSpaceTest`, `LinkSafeTreeSizeTest`, `DiskSpaceSizesTest`, `FakeSpaceSizesTest`, `ByteSizeTextTest`, `SpacesViewModelTest` |
| instrumented tests | `SpacesHomeScreenTest`, `SpacesHomeScreenFontScaleTest` (both with sizes seeded) |
| `.maestro/` flow + `scripts/` driver | `.maestro/space-scratch.yaml` + `scripts/space-scratch-driver.sh`; the size's own flow and driver with T4 |

Every port gets a `Fake…` in `data/fake/`, which is also what `AppContainer` defaults to.

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [ ] T1 — `SpaceDirs.clearScratch()` empties `tmp/` with the same primitive as `run/`, and
  `prepareWritableDirs` calls it: `SpaceDirsTest` (files and nested directories, a link unlinked and
  not followed, what the workspace holds survives, a no-op where nothing was provisioned) and
  `JupyterServerLauncherSpaceTest.start_clearsWhatAKilledRunLeftInScratch` (a real launcher over the
  fake proot and server scripts, seeded `tmp/` gone, a workspace file kept). Demo: the flow and
  driver above, with the marker across three starts.
- [ ] T2 — `SpaceSizes` port over `sizeTreeUnlinkingLinks` and `DiskSpaceSizes`, with
  `FakeSpaceSizes`: nested sums, a link not followed, a tree that is not there refused with its path.
- [ ] T3 — the home reads and draws it: `SpacesPanelState.sizeBytes`, the measure rule (each listed
  Space once, the acted Space again), the row text; `ByteSizeText` extended to GB/TB and moved to
  `ui/`; `SpacesViewModelTest` and both instrumented home tests, the font-scale one seeded with
  sizes.
- [ ] T4 — the item's demo: the size flow and driver, three start/stop cycles, `/tmp` and the row's
  number read against the disk, screenshots and dumps looked at; the ADRs, the building-blocks port
  row, the backlog row, and the PRD deleted.

## Out of scope

- Clearing or capping the workspace's caches (`~/.cache`, `~/.npm`, pip's cache): the developer's own
  files, visible through the size line; a Clear-cache verb would be its own `JD-NNN`.
- A per-directory breakdown of the size (image, workspace, scratch): the total answers "how big is
  this Space"; a breakdown is a second surface with nothing to decide on it yet.
- A live or polled size, and a size while a subscription is open.
- Bounding a running Space's `tmp/` — see Deviations.
