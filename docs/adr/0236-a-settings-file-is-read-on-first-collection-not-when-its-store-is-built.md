# ADR-0236 — A settings file is read when a value is first asked for, not when its store is built

Status: accepted
Date: 2026-12-12

## Context

`AppContainer` is built on the thread that draws a launch's first frame: `MainActivity.onCreate`'s
`setContent` reads `appContainer`, and the container is built once per process in
`app/src/main/java/com/jupydroid/app/JupydroidApplication.kt`. Five settings stores are built
there — theme, editor, explorer, launcher and terminal — and each initialised its
`MutableStateFlow` from a read of its own file (`theme-settings.json`, `editor-settings.json`,
`explorer-settings.json`, `launcher-settings.json`, `terminal-settings.json`). So the frame that
draws the Spaces home paid five synchronous opens, reads and JSON parses, none of which it displays.

The five `Disk*SettingsRepository` classes were 342 lines of one load-save-suppress shape, each with
its own `@file:Suppress("SwallowedException")` and its own copy of the same four rules: a missing
file is the default, an unparsable file is the default, an update replaces the whole document, and
the flow publishes only what the filesystem kept. A guard fixed in one of them could stay broken in
the other four.

Nothing in the ports asks for an eager read. `ThemeSettingsRepository`, `EditorSettingsRepository`,
`ExplorerSettingsRepository`, `LauncherSettingsRepository` and `TerminalSettingsRepository`
(`app/src/main/java/com/jupydroid/app/domain/port/`) each promise a `Flow` of one settings type and
an `update`, and each has a contract test and a `Fake…` under
`app/src/main/java/com/jupydroid/app/data/fake/`. One file per kind was already deliberate: a
screen's preferences are not another screen's, so two settings screens never share a write target.

## Decision drivers

- **The frame draws; it does not read.** The same thread's other disk work was moved off it in
  ADR-0234; the settings reads belonged to the same rule.
- **One guard, in one place.** Five copies of the load-save-suppress shape is change amplification
  the next fix would pay five times.
- **The ports are the map.** Their names, contract tests and fakes are how a newcomer finds an
  adapter, and the repair must not move them.
- **A stored preference is in force on the first frame that shows it**, and an update issued before
  anything collected must not be lost to the load that follows it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep five stores and move each read to a background thread | Smallest diff | Five copies of the race between a read and an update, and the shape still copied five times |
| One document behind one store and one port | One file, one class | One write target for every settings screen, and four ports collapsed into one |
| **One generic store behind the five facades (chosen)** | One guard, one atomic write, one load; the five ports, files, fakes and contract tests stay | The five facades stay shallow on purpose |

## Decision

**`DiskSettingsStore<T>` holds the shape once; each port keeps its own file and its own facade.**

- `DiskSettingsStore(stateDir, fileName, serializer, fallback, json, ioDispatcher)`
  (`app/src/main/java/com/jupydroid/app/data/disk/DiskSettingsStore.kt`) constructs without touching
  the disk. `values()` returns the stored `MutableStateFlow` with `onStart { load() }`, so the file
  is read once, on `Dispatchers.IO`, when something first collects. `load()` runs under its own
  `Mutex` and returns what the first read published, so every collector sees one read.
- `update()` calls `load()` first, then encodes the whole value, writes it atomically and publishes
  it only after the filesystem kept it. A write issued before any collection therefore replaces what
  the file holds rather than a default that would erase it.
- A file that cannot be read or parsed is the fallback, the guard each store carried, now written
  once. A write the filesystem refuses is thrown and publishes nothing.
- The five `Disk*SettingsRepository` classes stay as the ports' adapters, each naming its own file;
  the five fakes and the five port contract tests are untouched.
- **No schema registry.** A per-plugin JSON schema answers a plugin ecosystem this app does not
  have; each Kotlin settings type is its own schema.

### What holds it

`DiskSettingsStoreTest` pins the five behaviours:
`theFileIsReadOnFirstCollectionAndNotAtConstruction`, `theFileIsReadOnce`,
`aWriteBeforeAnyCollectionLands`, `anUnreadableFileReadsAsTheDefault` and
`aRefusedWritePublishesNothing`. `DiskThemeSettingsRepositoryTest`'s
`theStoredThemeIsReadOnFirstCollectionNotAtConstruction` pins the facade half: building a repository
reads nothing. The five port contract tests and the five disk-repository suites stay green
unchanged, so no port's promise moved.

## Consequences

- The first frame draws the store's default until the first collection delivers the stored value, as
  it did. Measured on the tablet, a cold launch's own frames draw the stored theme in every one of
  the six combinations of the device's night mode and the app's theme, so the wrong-theme flash this
  change was expected to leave alone is not drawn at all; a loading state drawn as the window's own
  background remains a screen decision with its own demo.
- A failed read now surfaces at the first collection rather than at construction. Nothing new is
  shown: the fallback is the default each store answered with before.
- A future reader will be tempted to collapse the five facades into one class behind one port. They
  stay because each carries a port's name, because the uniform port surface is how the adapters are
  navigated (`AGENTS.md`), and because one store behind one port would put every screen's preference
  in one file and one write target.
- The two mutexes are deliberate: the read mutex makes the load idempotent, the write mutex
  serialises whole-document writes, and `update` taking the load first is what keeps a write from
  landing on a value nobody read.
