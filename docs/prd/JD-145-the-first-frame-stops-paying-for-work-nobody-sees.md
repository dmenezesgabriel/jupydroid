# JD-145 — The first frame stops paying for work nobody sees

Milestone: `M13.5` · State: open · Depends on: — · Closes: `GAP-241`

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

A cold launch reaches its first frame without five settings files read on the thread that draws
it, and the release ships a startup profile that tells ART which code the launch runs — so the
launch and the notebook frames it leads into stop paying for work nobody sees.

### Completeness & UX states

An item about work no one sees changes no screen; what a person must never see is a regression.

| Dimension | Expected behavior |
|---|---|
| Loading | Unchanged: the first frame still draws the default settings until the stored value arrives, exactly as today, because `MainActivity` collects the flow with a default initial value; what changes is that the read itself no longer happens on the thread drawing that frame |
| Empty (with actionable CTA) | Unchanged |
| Error (cause + recovery / retry) | A settings file that cannot be read still reads as its default (the guard each store carries today); nothing new surfaces |
| Success | Every preference a user set is in force on the first frame that shows it, and after a relaunch |
| Persisted after kill & relaunch | Unchanged: five files, same names, same contents |
| Layouts & accessibility | Unchanged |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Run from a cold start on **`SM-X216B`** (the arm64 tablet; `AGENTS.md` rule 2). Numbers before and
after come from the same driver, same runs, same device.

1. With a theme other than the system's chosen in Settings, force-stop and launch repeatedly
   (`scripts/footprint-cold-path-driver.sh <label> 5`); record `TotalTime`/`WaitTime` per run and
   the median. Look at the first recorded frame: it is the stored theme, and no frame before it is
   the other one.
2. Scroll the 30-cell notebook and edit a text and an image cell
   (`scripts/footprint-notebook-driver.sh <label>`); record janky-frame percentages for scroll and
   both edit cases, and the run frame's share.
3. Repeat 1–2 on the build of this item. The cold-launch median and the run frame's jank are the
   readings the item is judged on; the frames are looked at, not only counted.
4. A launch that reads no file on the main thread: with StrictMode's disk-read check armed in a
   debuggable build, a cold launch logs no `StrictMode policy violation` for a file read.
5. Kill and relaunch once more: the theme, the explorer's collapsed section, the terminal's font
   size and the editor's bracket setting are all still what they were.

## Who else implements this

Two separate questions, and the references split: nobody ships an Android startup profile, and two
of the desktop references read settings without blocking their first paint.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e6906` | settings off the paint path: FULL · startup profile: ABSENT | `packages/settingregistry/src/settingregistry.ts:370`, `packages/fileeditor-extension/src/index.ts:431`, `packages/application/src/frontend.ts:110` | Plugins `await settingRegistry.load(id)` when they activate; the layout's `restored` promise is awaited by whoever needs saved state, not by the shell |
| `vscode@3f3380c6` | settings off the paint path: FULL · startup profile: ABSENT | `src/vs/workbench/services/configuration/browser/configurationService.ts:445`, `:612` | `initialize()` and `initializeConfiguration()` load the default, policy, application and user layers during startup, asynchronously |
| `vscode-jupyter@f01d80ca` | FULL (inherits it) | `src/client/common/configSettings.ts` | Reads through the workbench's configuration service; owns no store |
| `intellij-community@406a27a8` | PARTIAL | `platform/core-api/src/com/intellij/ide/util/PropertiesComponent.java` | Persistent properties are a lazily-read component, not a startup read |
| `termux-app@3df69d1d` | ABSENT | `app/src/main/java/com/termux/app/TermuxActivity.java:220` | Builds `TermuxAppSharedPreferences` in `onCreate`, on the main thread |
| `winlator@fb66541b` | ABSENT (no startup profile; settings path not examined) | — | — |
| the shipped rootfs | ABSENT | — | It is not an Android process; `GAP-241` is about the app's own frames |

**Count:** 0 of 7 ship a startup profile; 2 of 7 read settings away from the paint path and 2 more
read them lazily. No reference is a model for the profile; the two desktop references are models for
the settings store.

## Implementation inventory

### `jupyterlab@7f0e6906`

| Concern | Files |
|---|---|
| Domain model | `packages/settingregistry/src/settingregistry.ts` (`ISettingRegistry.IPlugin`, per-plugin schema) |
| Port / protocol | `packages/settingregistry/src/tokens.ts` (`ISettingRegistry`) |
| Adapter | `packages/settingregistry/src/settingregistry.ts`, over `IDataConnector` from `@jupyterlab/statedb` |
| UI entry point | `packages/fileeditor-extension/src/index.ts:431` — `Promise.all([settingRegistry.load(id), restored])` |
| Persisted state | the settings connector's own store (server-side in JupyterLab, `StateDB` in the app) |
| Empty / error / loading states | `SettingRegistry.load` rejects per plugin; each consumer decides |
| Edge cases it handles | settings changed while a consumer is active (signals); a schema the connector does not have |

### `vscode@3f3380c6`

| Concern | Files |
|---|---|
| Domain model | `src/vs/platform/configuration/common/configuration.ts` (`IConfigurationService`, `ConfigurationTarget`) |
| Port / protocol | the same file's `IConfigurationService` |
| Adapter | `src/vs/workbench/services/configuration/browser/configurationService.ts` |
| UI entry point | the workbench's own startup, `configurationService.initialize()` |
| Persisted state | `settings.json` in the user data profile, read through `IFileService` |
| Empty / error / loading states | `configurationModels.ts` (a missing or unparsable file reads as its default) |
| Edge cases it handles | policy, application, user and workspace layers over one resolved model |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the read happens | jupyterlab → first consumer awaits it · vscode → startup awaits the whole model · termux-app → main thread in `onCreate` | First-consumer keeps the frame path clear but lets the first frame show a default; startup-awaited costs launch time; main-thread costs a frame | First collection loads, once, on `Dispatchers.IO`, behind the port's existing `Flow`; the initial value a screen collects is the default, as it is today |
| One store or five | ours → five copies · both desktop references → one registry per kind | One generic JSON store typed by a `KSerializer` removes the copies; a registry with a schema is more than this app needs | One `DiskSettingsStore<T>` behind the five facades; the ports and their contract tests stay exactly as they are |
| Profile mechanism | references → none · Android → a generated baseline profile (`baseline-prof.txt`/`baseline.prof`) compiled by ART at install, or `androidx.profileinstaller` for older APIs | Generated profile needs a profileable release build and a device run; a hand-written list is a guess | Generated baseline profile; `minSdk = 32` (`app/build.gradle.kts:83`) means ART consumes it at install and `profileinstaller` is not needed — settled with evidence in T3 |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Settings store | five `data/disk/Disk*SettingsRepository.kt`, 69/69/69/69/66 lines, each `MutableStateFlow(loadValidated())` — five reads at container construction | `vscode@3f3380c6 src/vs/workbench/services/configuration/browser/configurationService.ts` | present and partial: five copies, read on the frame path |
| Settings fakes | five `data/fake/Fake*SettingsRepository.kt`, 121 lines total | — | present; stays, one per port |
| Port contract | `app/src/test/java/com/jupydroid/app/domain/port/*SettingsRepositoryContract.kt`, one per port | — | complete; T1 must keep all five green unchanged |
| Container disk work | `JupydroidApplication.kt:153` `buildContainer()` → `:167` `migrateNotebooksOnce`, `:148` and `:281` `getPackageInfo`, `:288-289` `getExternalFilesDir` twice | `jupyterlab@7f0e6906 packages/application/src/frontend.ts:110` | present and partial |
| Startup profile | none — `git ls-files` holds no `baseline-prof*`, `libs.versions.toml` no `profileinstaller` | none in any reference | absent |
| Measuring instruments | `scripts/footprint-cold-path-driver.sh`, `scripts/footprint-notebook-driver.sh`, `scripts/footprint_cold_path_report.py`, `scripts/footprint_notebook_report.py` | — | complete; reused, not rebuilt |
| Spaces size walk | `ui/spaces/SpacesViewModel.kt:206,221` `weighUnread()` walks a Space's tree on first draw | — | out of scope here (see below) |

## Deviations

- **The five files stay five files.** Merging them into one JSON document would make the store's own
  file a shared write target, and the ports are already one per kind of preference
  (`AGENTS.md`'s "one home per kind of logic"). One *implementation* behind five facades is the
  repair; one *file* is not.
- **No schema registry.** The reference's per-plugin JSON schemas answer a plugin ecosystem this app
  does not have; each Kotlin settings type is its own schema.

## Open decisions

- **The profile's generation path** (T3): the AGP Baseline Profile plugin needs a `:baselineprofile`
  module with a macrobenchmark, a profileable release manifest (`<profileable android:shell="true"/>`)
  and a device run; a hand-written `baseline-prof.txt` in `src/main` needs no new module but is a
  guess unless it is captured from a run either way. Decide with the measurement in the ADR.
- **The StrictMode check's scope** (T2): `detectDiskReads` in a debuggable build reports every read on
  the main thread, including the platform's and libraries' own. The ADR must say which violations
  fail the run and which are named as not ours, rather than silencing the check.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | unchanged (`ThemeSettings`, `EditorSettings`, `ExplorerSettings`, `LauncherSettings`, `TerminalSettings`) |
| `domain/port` | unchanged (the five `*SettingsRepository`) |
| `data/<mechanism>` | new `data/disk/DiskSettingsStore.kt`; the five `Disk*SettingsRepository.kt` become facades |
| `data/fake` | unchanged |
| `ui/<screen>` | unchanged (no screen changes; the theme gate is out of scope) |
| `di/AppContainer` | unchanged surfaces; the container no longer triggers a read |
| unit tests | new `DiskSettingsStoreTest`; the five `Disk*SettingsRepositoryTest` and five contract tests stay green |
| instrumented tests | none: the store is plain Kotlin over a `File`, and no screen changes |
| `.maestro/` flow + `scripts/` driver | none new: the footprint drivers measure it |

## Tasks

- [x] **T1 — One store behind the five ports, read on first collection.** A generic
      `DiskSettingsStore<T>` (file, `KSerializer`, default, `Json`, `ioDispatcher`) that constructs
      without touching the disk, loads once on the first collection (`Mutex`/`Deferred` idempotent,
      updates wait for the load so none is lost), and writes atomically as today. The five facades
      delegate; their file names, the five contract tests and the five fakes stay as they are. Red
      first: a facade constructed over a store file that changes after construction reads the new
      contents on first collection (construction read nothing); a write issued before any collection
      keeps what the file holds and lands in it.
- [ ] **T2 — The container's own disk work leaves the frame path.** `migrateNotebooksOnce` and the
      duplicated `getPackageInfo`/`getExternalFilesDir` calls move off the thread that builds the
      container, with the repository's first read still ordered after the migration. Red first:
      StrictMode's disk-read policy armed in a test, a launch that logs no violation from
      `JupydroidApplication`.
- [ ] **T3 — The release ships a startup profile.** The mechanism is the ADR's; the artifact is
      `baseline-prof.txt`/`baseline.prof` built into the release, generated from a run of the release
      on `SM-X216B`, with the ADR naming what was generated and the command that regenerates it.
- [ ] **T4 — The numbers, and the ship.** Steps 1–5 above, before and after, on the tablet; the ADR
      for the store and the profile; the backlog row edited, the PRD deleted.

## Out of scope

- The first-frame theme flash. `MainActivity` collects the theme with `ThemeSettings()` as its
  initial value, so a user who pinned light or dark already sees the system's theme for the first
  frame or two of every launch, and this item does not change that: removing the flash needs a
  loading state drawn as the window's own background, which is a screen decision with its own demo.
- The Spaces home's per-Space size walk (`ui/spaces/SpacesViewModel.kt:221`). It is a background read
  started at first draw, not part of the container's build; a repair changes when the home first
  paints a row, which is its own item.
- The notebook's outputs cache and the cell composition policy (JD-115, shipped): those frames are
  measured here as the item's evidence, not redesigned here.
- Compose runtime or pager changes: a profile changes what ART compiles, not what the code does.
