# ADR-0234 — A launch's disk work leaves the frame path

Status: accepted
Date: 2026-12-12

## Context

`AppContainer` is built on the thread that draws a launch's first frame: `MainActivity.onCreate`'s
`setContent` reads `appContainer`, and the container is built once per process
(`app/src/main/java/com/jupydroid/app/JupydroidApplication.kt`, `buildContainer`). Three kinds of
work sat on that thread and none of it is drawn:

- **The notebook migration.** `migrateNotebooksOnce` asked `stamp().exists()` on every launch, and on
  the one launch that needed it copied and deleted a legacy directory before the ports read the
  workspace (`NotebookWorkspaceMigration.runOnce`).
- **The build's version, twice.** `packageManager.getPackageInfo(packageName, 0).versionName` at
  `errorLogOrigin()` and again for the fetched image's `User-Agent` - two binder calls to the package
  manager.
- **The app-specific external directory, twice.** `Context.getExternalFilesDir(null)` builds the
  external-storage paths and *creates* the directory it answers with, so the two calls at the error
  log and the sharer were two asks of a write on the frame path.
- **The ports the same frame built.** The recents store read `recent-documents.json` in its
  constructor, and the notebook repository made its root in `init` - both while the Spaces home
  composed, since that is where base's ports are asked for.

The five settings stores were already off that path: each reads its file on the first collection,
not in its constructor (`DiskSettingsStore`).

Ordering is the constraint that makes the migration more than a `launch { }`: base's ports are built
during the first composition (`Navigation.kt`, `appContainer.portsOf(backStack.enteredSpaceId())`),
so a read that beat the move would list a workspace the move had not finished - the legacy notebooks
would be missing from the explorer and from search until the next launch.

## Decision drivers

- The frame draws; it does not read.
- The order stays right: no read of the migrated tree before the move lands in it.
- One rule per concern, not a per-call-site exception: a gate at the port boundary, one version
  constant, one directory.
- Debuggable builds keep the check that catches a regression, so the next launch that reads the disk
  on its frame thread fails a run rather than passing quietly.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Make `AppContainer.portsOf` suspend and await the move before any port exists | One await for every consumer | The composition, every document act and every navigation caller pay for one `await()` they do not need, to hide a wait that belongs to the read |
| Gate every Space's reads on the one migration | One branch fewer | Only base's workspace is migrated; a failed move would fail every Space's reads |
| Run the move on `applicationScope` and let the first reader await it (chosen) | The frame path is empty and the order is kept where it is needed; the references await at the consumer too (`jupyterlab@7f0e6906` `packages/fileeditor-extension/src/index.ts:431` awaits `settingRegistry.load`) | Three adapters grew one parameter |
| Keep one `getPackageInfo` call, hoisted | No build-feature change | Still a binder call on the frame, and a second consumer to keep in step |
| `BuildConfig.VERSION_NAME` (chosen) | A compile-time constant from the same `versionName` the manifest carries | Enables a build feature this module had turned off |
| Resolve `getExternalFilesDir` eagerly, once | One ask | Still a directory creation while the frame draws |

## Decision

**The move is launched, the reads await it, and nothing else touches the disk while the container is
wired.**

- `buildContainer` starts `workspacePrepared = applicationScope.async { migrateNotebooksOnce(...) }`
  before it builds anything, and `enteredSpacePortsOf` hands base's notebook repository, workspace
  repository and searcher `awaitPreparation = { workspacePrepared.await() }`. Each adapter calls it
  as the first statement of every read and write, inside its IO dispatcher, so the wait is off the
  main thread and the move still lands before the first read. A second Space has nothing to wait for
  and gets `{}`.
- The version is `BuildConfig.VERSION_NAME` (`app/build.gradle.kts`, `buildFeatures.buildConfig`),
  used by `errorLogOrigin` and the fetched image's `User-Agent`.
- `getExternalFilesDir(null)` is one process-level `by lazy`, resolved by the first call that needs
  it; the error log and the sharer reach it through `LazyErrorLog` and `LazyErrorLogSharer`, so the
  directory is created by the call that writes, shares or crashes - never while the frame is drawn.
- The other two writes the ports factory did while the frame drew moved the same way: the recents
  list is read on the first collection of `observeRecents()` and before a record's first transform
  (`DiskRecentDocumentsRepository`), and `DiskNotebookRepository` no longer makes its root in a
  constructor - the write that needs the directory makes it.
- A debuggable build arms StrictMode's disk-read check on the main thread
  (`reportDiskReadsWhenDebuggable`). Release builds carry no check: it is an instrument for whoever
  is measuring, not for the person using the app.

### What the check fails, and what it names as not ours

The check reads each cold launch's own `logcat.txt`
(`scripts/footprint-cold-path-driver.sh` keeps one per run) for `StrictMode policy violation` with a
disk-read violation, and classifies each by its stack.

- **Fails the run:** any violation whose stack reaches a **file operation** the app asked for - a
  `readText`, an `open`, a `listFiles`, or a `File.exists`/`mkdirs` called from
  `com.jupydroid.app`, as opposed to one the platform performs below it. That is the app's own read
  on the frame thread, and it is what the check exists for. The pre-fix build showed four of them:
  `NotebookWorkspaceMigration.runOnce`'s stamp check from `buildContainer`,
  `DiskRecentDocumentsFile.readAll`'s read from `enteredSpacePortsOf`, and
  `File.mkdirs` from `DiskNotebookRepository`'s constructor.
- **Named, not ours:** `android.app.ContextImpl.ensurePrivateDirExists`/`getDataDir` calling
  `File.exists`. Every `Context.getFilesDir()`, `getCacheDir()` or `getDataDir()` performs that stat
  on its way to answering, and the container names its private directories while it wires the ports
  (`spacesDir`, `File(filesDir, …)`). The alternative is to resolve those directories on a background
  thread and hand the container a `File` it cannot obtain without the same stat, which is a loading
  state this app does not have. The policy is never relaxed to silence one, and a new stack is read
  before it is dismissed.

### Measured on `SM-X216B`

A debug build carries the check; a release cannot, so the numbers below are the debug build's and
are not comparable to the release cold-launch medians the item is judged on (those are the release's,
read by `scripts/footprint-cold-path-driver.sh`).

- **Before** (the pre-fix launch, with the move back on the frame thread): **17** disk-read
  violations, four of them the app's own file operations, the migration's stamp check among them.
- **After** (this build, three cold launches): **12** violations on every run, **all**
  `ContextImpl`'s directory-ensuring stat, and none of the app's own; `TotalTime` 1803, 1432 and
  1488 ms on the debug build; the Spaces home drew dark with base's row intact on every run.

## Consequences

The launch's frame path is wiring only, and the migration's failure mode changed: it used to throw
out of `buildContainer` and take the launch with it, and it now reports at the first read of base's
workspace, where a failed read is already an error a screen shows. A second Space is unaffected by
it. `buildConfig` is on for the module, which adds one generated class per variant; R8 drops it from
a release when nothing reads it.

### What holds it

Three tests read a tree the preparation writes from inside the gate:
`DiskNotebookRepositoryTest.theFirstReadWaitsForTheNotebooksToBeMovedIn` fails with "no notebook file
for id 'Notes.ipynb'" when the read does not wait, `DiskWorkspaceRepositoryTest`'s
`theFirstListingWaitsForTheWorkspaceToBePrepared` lists nothing, and
`DiskWorkspaceSearcherTest.theWalkWaitsForTheWorkspaceToBePrepared` finds no hit. `LazyErrorLogTest`
and `LazyErrorLogSharerTest` fail at construction ("the log was built while the container was being
wired") when either port is built eagerly again, `DiskNotebookRepositoryTest.buildingItCreatesNothingOnDisk`
pins the constructor's silence, and
`DiskRecentDocumentsRepositoryTest.theStoredListIsReadOnFirstCollectionNotAtConstruction` pins the
recents read to the first collection.

The trade a future reader will be tempted to "fix" is the `awaitPreparation` parameter on three disk
adapters: it is not needed by any test that builds them, and its default does nothing. It is there
because the workspace they read is prepared asynchronously by the composition root, and burying that
wait inside the composition root instead is what the options table above refuses.

