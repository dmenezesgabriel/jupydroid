# AUD-017 — The app's footprint on the install devices

Milestone: `M13` · State: in-progress · Depends on: `AUD-016` · Closes: —

> An **audit** item, so this is not `_TEMPLATE.md` filled in. What an `AUD-NNN` ships is a
> *measurement* rather than a screen
> ([ADR-0067](../adr/0067-a-parity-ledger-stores-verdicts-and-produces-its-counts.md)), so the
> template's Outcome, Demo, Maestro flow and domain→port→adapter Surface are replaced by what is
> examined and the command that reproduces each reading. The two load-bearing sections stay: a row
> per reference, and a gap analysis against our own code.
>
> **Deleted when the item closes.** Its durable residue is the ledger section, an ADR per
> `undocumented` verdict, a `GAP-NNN` per `absent` one, the fix items it names and the code
> comments — nothing else ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## What is examined

One area — **the app's own footprint while every feature is kept** — taken through four questions at
once on a pinned journey, never four sweeps across the tree. The backlog row names the four
families the findings fall into: retention leaks, duplicate work, oversized artifacts and payloads.

| # | Reading | The predicate it produces |
|---|---|---|
| 1 | **Memory** | the app process's PSS/RSS, its summary split and its object counts (`Activities`, `Views`, `AppContexts`, `WebViews`, binders) in a named state |
| 2 | **CPU** | cold-launch time, idle CPU after settling, per-action CPU and frame statistics, read from the platform's own counters |
| 3 | **Storage** | APK payload, app data and cache, the Space's own directories, logs and caches, each attributable to a path |
| 4 | **Pathologies** | what grows across cycles (retention), what is done more than once for one result (duplicate work), and what is larger than the feature needs (artifacts and payloads) |

**Pinned journeys — the item's first pin.** A reading only means something beside another reading
of the same state. Each task names the journey it measures; the state is reproduced from a cold
start, with the app force-stopped and the previous run's process gone.

| Journey | State | Devices |
|---|---|---|
| **J1 cold path** | force-stop → `am start -W` → Spaces home, settled | tablet and `dev36` |
| **J2 notebook** | open a fixture notebook, render its outputs, scroll, edit | tablet and `dev36`; a cell run is tablet only |
| **J3 long session** | ten tabs, repeated open/close, rotation, background/foreground | tablet and `dev36`; `dev36` at an 800x1000 logical window, and the transcript is the tablet's |
| **J4 artifacts** | the built APK, its assets, the shipped rootfs, the app's data/cache | host and tablet; `dev36` for the debug APK |
| **J5 runtime** | start the Space server, its kernel, the language server, open a terminal | tablet only |

`dev36` is the x86_64 emulator: it has no arm64 rootfs, so `MainActivity` falls back to
`FakeKernelGateway` and every cell reads its source back. J2's cell run and J5 are therefore
**not** measured there; the UI half of J2 is.

**Found while scoping — measured, not guessed.** These shape the tasks and are re-measured at T1:

- On `SM-X216B`, the installed release (`0.8.0`, not debuggable) reports
  `am start -W -S -n com.jupydroid.app/.MainActivity` as `TotalTime: 701`, `WaitTime: 751`, and
  `dumpsys meminfo` ten seconds later as `TOTAL PSS: 85860` kB, `TOTAL RSS: 129840` kB,
  `Activities: 1`, `Views: 9`, `AppContexts: 6`, `WebViews: 0`.
- `dumpsys diskstats` reports the app as `App Sizes: 242079232`, `App Data Sizes: 2129649664`,
  `Cache Sizes: 266240` bytes. The 2.13 GB is the Space data under `files/spaces/`, not the APK.
- The built debug APK is 244,538,914 bytes; the unsigned release APK is 159,264,365 bytes; the
  installed base APK is 222,349,289 bytes.
- `app/src/main/assets` is 158 MB: `spaces/base/rootfs-arm64-v8a.tzst` is 104 MB and
  `spaces/gnu/gnu-arm64-v8a.tzst` is 60 MB.
- `app/src/main/assets/space-tools/` ships `docker_test.py`, `jupydroid_proot_test.py` and
  `ruff.toml` beside the tools, and a local `__pycache__/` sits there untracked. Whether either
  reaches the packaged APK is a T4 measurement, not a conclusion.
- The tablet's `adb root` is refused (production build). `am dumpheap` and `run-as` therefore do not
  work on the installed release; `perfetto`, `dumpsys`, `top` and `am` do.
- `dev36`'s `dumpsys diskstats` prints the totals (`Data-Free`, `Cache-Free`) but no `Package Names`
  arrays, so the cold-path table prints `data MB` as `n/a` there; the APK size still comes from
  `pm path`. The tablet's arrays are the storage reading.
- The first cold launch on `dev36` is about twice the steady one (JIT/dexopt warms the image), so the
  five-run table's median is the steady reading and run 1 is kept beside it.
- No release keystore is available locally. Installing a debug APK over the installed release would
  fail on the signature and require an uninstall, which deletes the tablet's Spaces. The tablet
  therefore measures the **installed release**; `dev36` measures a debug build.

## The surface, produced

Never stored ([ADR-0067](../adr/0067-a-parity-ledger-stores-verdicts-and-produces-its-counts.md)).
Every number a task reports is printed by the command beside it:

```sh
# J1, one device, five cold launches; the device is the one ANDROID_SERIAL names
ANDROID_SERIAL=<serial> scripts/footprint-cold-path-driver.sh <label> 5

# J1 on the x86_64 emulator, from a cold boot and the debug APK already built
devjob scripts/footprint-dev36-driver.sh <label> 5

# the parsers the driver composes, each runnable alone
python3 scripts/read_am_start.py <run>/am-start.txt
python3 scripts/read_app_memory.py <run>/meminfo.txt
python3 scripts/read_app_storage.py <run>/diskstats.txt
python3 scripts/footprint_cold_path_report.py <driver-output-directory>

# the existing stage timeline, on a logcat the driver captured
python3 scripts/cold_path_report.py <run>/logcat.txt

# J5's boot and idle, three cycles on the tablet; then each reading's own parser
ANDROID_SERIAL=<serial> scripts/footprint-runtime-driver.sh <label> 3
python3 scripts/read_space_processes.py <out>/cycle-1/idle
python3 scripts/footprint_runtime_report.py <out>
python3 scripts/make_footprint_runtime_notebook.py

# J5's import cost and directory growth, three graceful cycles, a killed server and a recovery one
ANDROID_SERIAL=<serial> scripts/footprint-runtime-growth-driver.sh <label> 3
python3 scripts/read_runtime_growth.py <out>
python3 scripts/read_import_profile.py <out>/cycle-3/importtime-3.txt jupyter_server.serverapp
python3 scripts/read_cell_run.py <out>/cycle-3/cell.txt
python3 scripts/make_footprint_growth_notebook.py
```

The evidence itself — screenshots, UI dumps, logcat, `dumpsys` captures, the driver's summary —
stays local under `evidence/<step>/` and is never committed ([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

Verify by reading code; cite `<project>@<sha> <path>` (pinned SHAs in [`../README.md`](../README.md)).
The question has two halves: does a reference **ship a footprint measurement** for its client, and
what does it own of the **footprint techniques** a finding can adopt.

| Reference | Measures its own footprint | Footprint machinery it owns | Approach in one line |
|---|---|---|---|
| `jupyterlab` | partial | full | notebook windowing (`packages/notebook/src/widget.ts`: `windowingMode` of `full`/`defer`/`contentVisibility`/`none`, placeholders for off-screen cells), an `LruCache` (`packages/coreutils/src/lru.ts`), and output disposal (`packages/outputarea/src/widget.ts`) |
| `vscode` | yes (startup) | full | a virtual scrolling engine that renders only the viewport (`src/vs/base/browser/ui/list/listView.ts`) and a startup CPU profile switch (`src/vs/platform/environment/node/argv.ts`: `prof-startup`, `prof-startup-prefix`), beside `performance.mark` spans |
| `vscode-jupyter` | no | partial | disposable kernel/controller lifetimes (`src/notebooks/controllers/liveKernelSwitcher.ts`, `src/notebooks/controllers/pythonEnvKernelConnectionCreator.node.ts`) |
| `intellij-community` | no | full | small-footprint collections (`platform/util/base/src/com/intellij/util/containers/CollectionFactory.java`: `createSmallMemoryFootprintMap`/`Set`) and parent/child disposal (`platform/util/src/com/intellij/openapi/util/Disposer.java`) |
| `termux-app` | no | partial | a preallocated ring of rows for screen plus transcript (`terminal-emulator/src/main/java/com/termux/terminal/TerminalBuffer.java`) and a 4 KiB chunked stream copy (`app/src/main/java/com/termux/app/api/file/FileReceiverActivity.java`) |
| `winlator` | yes (storage) | partial | `StorageInfoDialog` walks a container's `drive_c`, its cache and the global cache off the UI thread (`app/app/src/main/java/com/winlator/contentdialog/StorageInfoDialog.java`, `app/app/src/main/java/com/winlator/core/FileUtils.java`: `getSizeAsync`) |
| the shipped rootfs | no | partial | Jupyter Server's runtime files are per-start and upstream prunes only a dead `jpserver-<pid>.json`; the app clears its own `run/` before a start (`app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`) and measures import cost with `scripts/read_import_profile.py` |

**Count:** 2 of 7 measure a footprint of their own (VS Code's startup profile, Winlator's storage
dialog); 7 of 7 own at least one technique a finding can adopt. What that says: the client-side
measurement is ours, built the way `read_*` measurements are; the references give the repair
vocabulary, not the harness. Their techniques disagree in home — windowing and caches in the
notebook, virtualized lists in the workbench, disposal in the editor, chunked streams in the
terminal — which is open decision 4.

## What already exists — reuse, never rebuild

- **`scripts/cold_path_report.py`** — reads the `JupydroidSpace` stage timeline and
  `ActivityTaskManager`'s `Displayed` line out of a logcat; J1 reuses it for the stage split and
  does not rebuild it.
- **`ProcessFootprint`** (`app/src/androidTest/java/com/jupydroid/app/data/space/ProcessFootprint.kt`) —
  PSS and CPU from `/proc`, already used for the server and kernel; J5 reuses it.
- **`ServerBootProbeDeviceTest`** — the server boot split and idle PSS/CPU rows; J5 reuses them.
- **`read_import_profile.py`** — self time by top-level package from `-X importtime`; J5 uses it.
- **`read_apk_native_libs.py`** — reads an APK's native libraries and RELRO; J4 extends the same
  idea to the payload's other groups rather than opening the APK by hand.
- **`dumpsys diskstats`** — already prints `App Sizes`, `App Data Sizes` and `Cache Sizes` as arrays
  indexed by `Package Names`; no root is needed. J1/J4 read it.
- **The existing driver rules** — `scripts/check_driver_isolation.py` (`$ADB` with its fallback, no
  bare `adb`, a seed reset, Maestro targeting) and `maestro-run.sh`'s device helper.

## Gap analysis — ours today vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Cold-start time | `scripts/cold_path_report.py` reads the logcat stages; `am start -W`'s own `TotalTime` is unread | `vscode@3f3380c6 src/vs/platform/environment/node/argv.ts` (`prof-startup`) | **partial** — stages but no launch-time table |
| App-process memory | nothing reads `dumpsys meminfo`; `ProcessFootprint` covers Space processes only | `winlator@fb66541b app/app/src/main/java/com/winlator/contentdialog/StorageInfoDialog.java` (off-thread size walk) | **absent** |
| Retention across cycles | nothing counts objects before and after a cycle | `intellij-community@406a27a8 platform/util/src/com/intellij/openapi/util/Disposer.java` | **absent** |
| Storage | `dumpsys diskstats` is unread; `GAP-147` says no surface measures a Space | `winlator@fb66541b .../StorageInfoDialog.java` | **absent** |
| APK payload | `read_apk_native_libs.py` reads only the native libraries | `winlator@fb66541b .../core/FileUtils.java` (`getSizeAsync`) | **absent** for assets/dex/res |
| Whole-file reads | `GAP-049` (search), `GAP-190` (shared stream) | `termux-app@3df69d1 app/src/main/java/com/termux/app/api/file/FileReceiverActivity.java` (4 KiB chunks) | **recorded**, not repaired |
| Main-thread state reads | `GAP-070` | `winlator@fb66541b .../FileUtils.java` (off-thread walk) | **recorded**, not repaired |
| Runtime files | `GAP-192`; `SpaceDirs.clearRuntime` clears a Space's `run/` before a start | the shipped rootfs's `jupyter_server` prunes only a dead `jpserver-<pid>.json` | **recorded**, not repaired |
| Notebook off-screen cost | nothing measures it; the whole notebook is composed | `jupyterlab@7f0e6906 packages/notebook/src/widget.ts` (`windowingMode`) | **absent** |
| Terminal transcript | `TerminalEmulator.MAX_TRANSCRIPT_ROWS = 50_000`, default 1,000 | `termux-app@3df69d1 .../TerminalBuffer.java` (preallocated ring) | **adapted**, unmeasured |

State: absent on the measurement side. This item builds the measurement first; the repairs it
finds become `GAP-NNN` rows and `JD-NNN` items with their own sessions and demos.

## Deviations

- **The tablet measures the installed release.** It carries 2.13 GB of Spaces and no release
  keystore exists locally; a debug install would delete them. The debug build is measured on
  `dev36`, where the app has no Spaces to lose. Heap-internal claims that need a debuggable process
  are reproduced on `dev36`, not on the tablet.
- **The runtime is weighed through the platform's counters, not the instrumented probe.**
  `ProcessFootprint` and `ServerBootProbeDeviceTest` read `/proc` and the server's log from inside
  the app's process, which needs a debuggable target; the installed release is not, and its key is
  absent. J5 therefore reads the boot from the app's own stage log, each Space process's PSS/RSS
  from `dumpsys meminfo <pid>` and its CPU from `/proc/<pid>/stat`, and the interpreter's import
  from a notebook cell carried out through the server's contents API. The probe's readings of the
  same quantities stand where a debuggable arm64 install exists.
- **The growth cell prints the server's port and token, and the host fetches through them.**
  `run-as` is refused on the installed release, so the only process that can read
  `run/jpserver-<pid>.json` is one inside the Space: a cell prints its `port` and `token`, the host
  forwards the port and transfers the profiles through `/api/contents`. The token is minted per
  launch; the evidence is scrubbed with `scripts/scrub_device_secrets.py` after the run.
- **The profile runs the server's interpreter, not the kernel's.** The default kernel is the gnu
  payload (`app/src/main/java/com/jupydroid/app/data/space/SpaceKernelSpec.kt`), so its
  `sys.executable` has no `jupyter_server`; the server is musl's `/usr/bin/python3`
  (`app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt`). The cell runs that path with
  the server's environment (`PYTHONUSERBASE=/pkgs`, the kernel's glibc preload removed), which is
  what the runtime's own import pays.
- **The cell stamps its run time, and the driver requires it.** The app saves an executed cell's
  output into the notebook, so the next cycle opens holding the previous cycle's numbers. The cell
  prints `RUN-AT <epoch>` first, and the driver accepts an output only when that epoch is at or
  after the moment it pressed Ctrl+Enter; a saved output can therefore never stand for the new run.
- **`/run` is counted by kind, not listed.** The Space's `run/` holds hundreds of kernel IPC
  socket files, and the app draws a text output whole only up to 30 lines. The cell prints the
  total and the counts of kernel IPC sockets, server files and other files, so the block fits and a
  cut one still fails the reader's count check.
- **A killed server is a force-stop.** The installed release is not rootable, so no targeted
  `kill -9` is available; the kill cycle ends with `am force-stop`, and the recovery cycle's
  reading is what the next start leaves in `run/`. A process that survives is recorded, never
  cleared by resetting the device.
- **The shipped rootfs is the installed APK's.** J4 extracts `assets/spaces/*/*.tzst` from the
  pulled installed release and records their sha256 beside the working-tree assets; the installed
  0.8.0 blobs differ from the rebuilt tree. The installed blobs are the shipped reading; the built
  release's are the next release's.
- **PSS is the app's share; RSS is the bound.** Both are reported, never one as the other. A
  shared page is counted once in PSS and whole in RSS, so a row says which it is.
- **No new profiler dependency and no `profileable` flag.** `dumpsys`, `am`, `perfetto`, `top` and
  `/proc` are the platform's own measurements. A trace that needs more is an open decision, not a
  dependency added before a reading asks for it.
- **No Maestro flow.** Nothing on screen changes; the reproducing commands are the evidence (the
  `AUD-NNN` exception to the device gate). The app is still driven with real `adb` input, and the
  frames and dumps are looked at.
- **`dev36` excludes the kernel rows.** Its fake gateway answers without a Space; a cell run there
  proves nothing about the runtime
  ([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).
- **`dev36` runs J3 at an 800x1000 logical window.** The app draws two panes only at Expanded width
  (`PaneDirective.kt`: 840 dp and up), and its natural 320 dp window is one pane, where the bar that
  mints a second tab is not drawn. The override is 800x1000 at the emulator's 160 dpi; rotated to
  the wide frame it is 1000x800, the same two widths the tablet measures.
- **`tabs_seen` is the strip's visible tabs, not the opened count.** A strip that overflows does not
  put the tabs scrolled off it in the accessibility dump: the tablet's wide frame carries 8 labels
  of ten, its narrow frame 7, and `dev36`'s wide frame 5. The ten opens and ten closes are what
  count the tabs; the dump is the visible reading.

## Open decisions

- **How many runs and how long to settle.** T1 pins five cold launches and ten seconds after
  `am start -W` returns. A later task may lengthen the settle for a screen that keeps working after
  its first frame; the PRD records the change rather than hiding it in a driver flag.
- **`am start -W` or the logcat `Displayed` line as the cold-start number.** T1 reports both: the
  platform's own `TotalTime` is what a person waits for the activity, and `cold_path_report.py`
  splits the stages behind it.
- **What a `defect` is here.** A reading that contradicts a rule the code states about itself (a
  cap it documents but does not enforce, a file it says is streamed but reads whole) is a defect
  and gets a red test first. A number that is merely larger than a reference's is a `GAP-NNN`, not
  a defect.
- **Where a repair lives if a finding demands one.** The call site, a domain type, or a data
  adapter — decided by the finding, not in advance. A repair that removes a feature is out of
  scope even if it would improve the number.
- **Whether any trace instrumentation is warranted.** Not before a task has a reading the platform's
  counters cannot answer; `perfetto` is tried first.

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] **T1 — the cold path, weighed on both devices.** `scripts/read_am_start.py`,
  `scripts/read_app_memory.py`, `scripts/read_app_storage.py` and
  `scripts/footprint_cold_path_report.py`, each with fixture tests; the adb-only
  `scripts/footprint-cold-path-driver.sh`; the `dev36` boot/install harness
  `scripts/footprint-dev36-driver.sh`. Five cold launches on `SM-X216B` (installed release) and on
  `dev36` (debug), screenshots and UI dumps at each settle, the stage split from the captured
  logcat. Findings become rows for T6; a defect is fixed red-first.
- [x] **T2 — the notebook path.** J2: a fixture notebook with outputs, scrolled and edited; PSS,
  `dumpsys gfxinfo` frame statistics and CPU on the tablet; the image/base64 and output-render
  paths read for duplicate work. A cell run is tablet only.
- [x] **T3 — the long session.** J3: ten tabs, repeated open/close, rotation and background/foreground;
  object counts and PSS across cycles, terminal transcript behaviour, what survives when it should
  not.
- [x] **T4a — the payload artifacts, read on the host.** J4's payload half: APK groups (assets, dex,
  lib, res) for the built debug APK, the built unsigned release and the installed release; the
  shipped rootfs's contents, `space-tools`' test files and `__pycache__`, the release's
  `isMinifyEnabled = false`, the assets tree and the app data/cache split. `read_apk_payload.py`
  and `read_rootfs_payload.py` with fixture tests; the adb-only
  `scripts/footprint-artifacts-driver.sh`. Findings become rows for T6; a defect is fixed red-first.
- [x] **T4b — the Space's own directories, read on the tablet.** J4's remaining half: the Space's
  directories through a `du`-printing notebook cell, because the installed release is not
  debuggable and its terminal's rows are drawn rather than composed. `read_space_dirs.py` and the
  notebook fixture with tests; `scripts/footprint-space-size-driver.sh` on the tablet; the app
  data/cache split beside the Space's directories. Findings become rows for T6.
- [x] **T5a — the runtime boot and idle footprint.** J5's first half: the server's start and the
  kernel's spawn and handshake, read from the app's stage log; the PSS, RSS and idle CPU of the
  server, its kernel(s), the language server and a terminal, three cycles on the tablet with
  13 s of settle and a 30 s idle window each. Every cycle ends with the Space's own Stop and a
  force-stop, which closes the language server's pipes; a process that survives is recorded,
  never cleared by resetting the device. `read_space_processes.py` and
  `footprint_runtime_report.py` with fixture tests; `scripts/footprint-runtime-driver.sh`;
  screenshots and UI dumps at each state. Findings become rows for T6; a defect is fixed red-first.
- [x] **T5b — the import cost and the runtime directories' growth.** J5's second half: the Space's
  interpreter profiled with `-X importtime` and read by the existing `read_import_profile.py`
  after a contents-API transfer; `run/` and `pkgs` read by a `du`-printing cell across cycles,
  including a killed server, and compared for growth. Findings become rows for T6.
- [ ] **T6 — the verdicts and the close.** Per finding: the reference verdict, our-state verdict and
  the obligation — `absent` → `GAP-NNN` (next free ≈ `GAP-219`), `undocumented` → an ADR,
  `defect` → a red-first fix in this slice. The ledger's `## Footprint — AUD-017` section and
  Areas row; the `JD-NNN` fix items (next free ≈ `JD-114`); this PRD deleted; the backlog row
  edited and `← next` moved.

## Out of scope

- **Building the repairs.** Findings become `GAP-NNN` rows and `JD-NNN` fix items with their own
  sessions, PRDs and demos; this slice fixes only `defect`s, red first.
- **Removing a feature to improve a number.** Every feature stays; an artifact that cannot shrink
  without losing one is a `GAP-NNN`, not a cut.
- **The emulator's kernel rows.** `dev36` has no arm64 Space; J2's cell run and J5 are tablet only.
- **A Maestro flow.** Nothing on screen changes; the measurement commands are the evidence.
