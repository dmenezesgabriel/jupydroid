# ADR-0128 — A Space's server starts with an empty `run/`

Status: accepted; its "a postmortem reads its logs before the next start" consequence is amended by
[ADR-0167](0167-a-spaces-server-log-rotates-into-its-own-archive-under-the-error-logs-caps.md), and
its "every file in `run/`" clear is amended 2026-12-01 to reach every *entry type* (see "The clear
removes every entry type", below)
Date: 2026-10-31

## Context

A server stopped by a kill removes nothing from `run/` (`JUPYTER_RUNTIME_DIR`). The tablet held 17
servers' worth: `jpserver-<pid>-open.html`, `jpserver-mcp-<pid>.json` and the kernels' connection
files. Every file is `0600` and every token in them dead, so the cost was a directory that grows
without bound. The launcher deleted only `jpserver-<pid>.json`, so a dead port was never read, and
upstream prunes that one file alone, lazily (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`,
`list_running_servers`).

## Decision drivers

- Nothing a former server left is read by a later one.
- A killed server's token-bearing `-open.html` does not outlive the next start.
- No file in `run/` that a start needs is deleted.

## Options considered

| Question | Options | Chosen |
|---|---|---|
| The `-open.html` | leave it and clear it at start; `ServerApp.no_browser_open_file` (`serverapp.py`, line 1768) | clear it at start. `no_browser_open_file` is declared without `.tag(config=True)`, so the server logs `Config option `no_browser_open_file` not recognized by `ServerApp`` and still writes the page; it cannot be set from argv or a config file |
| What a start clears | the files of the server (`jpserver-<digits>.json`), as before; every file in `run/` | every file: the logs are truncated by the redirect that opens them and are written after the clear, and the SIGSYS log is in `tmp/`, so nothing in `run/` outlives a start |
| Home | `JupyterRuntimeFile`; the launcher; `SpaceDirs` | `SpaceDirs.clearRuntime()`: it owns `runtime`, and `ensure()` is its provisioning twin |

## Decision

**`JupyterServerLauncher.start` calls `SpaceDirs.clearRuntime()` after `stop()`, which empties `run/` and keeps the directory.** The running server's own `jpserver-<pid>-open.html` stays until it stops.

`JupyterRuntimeFile.clear` had no other caller and is removed. A Space whose `run/` was never
provisioned is left alone: clearing creates nothing.

## Consequences

- `run/` holds one server's files: its `jpserver-<pid>.json`, `jpserver-mcp-<pid>.json`, kernels'
  connection files, its `ipc` sockets and `jupyter_server.log` (and `startup.log` where a Space has a startup script).
- A start deletes what the previous run left in `run/`, so a postmortem of a killed server reads
  its logs before the next start, not after.

## The clear removes every entry type (amendment, 2026-12-01)

The decision above held and its implementation did not. Measured on `SM-X216B` with the shipped
0.8.0 and the same behaviour on the `dev36` emulator: a regular file placed in `run/` was removed by
the next start, and a FIFO and every `kernel-<uuid>-ipc-<n>` Unix socket a killed session left were
not - 361 entries on the tablet, of which 356 were sockets. `rm` of the same socket from inside the
Space removed it, so the directory was reachable and the platform was not refusing the unlink.

The fault was the fold `File.deleteRecursively()` is built on, `delete() || !exists()`. On Android
`File.delete()` and `File.exists()` both answer false for a non-regular entry, so the fold returned
`true` and `SpaceDirs.clearRuntime()`'s `check(...)` never fired: the start proceeded beside the
dead kernels' sockets.

**`SpaceDirs.clearRuntime()` now lists with `Files.newDirectoryStream` and removes each entry with
`deleteTreeUnlinkingLinks`** (`app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeDeletion.kt`,
the image replacement's link-safe `Files.delete` walk), then reads the directory back and fails the
start with the entries still there. One mechanism covers sockets, FIFOs, directories, links and
regular files; nothing consults `File.exists()` on the way.

The device half is `SpaceRunClearDeviceTest`
(`app/src/androidTest/java/com/jupydroid/app/data/space/SpaceRunClearDeviceTest.kt`): a temporary
Space whose `run/` holds a regular file, a nested directory, a Unix socket and a FIFO, cleared to
empty - the test fails before this amendment on the socket and the FIFO. The JVM half is
`SpaceDirsTest`, which cannot see the fault (a desktop JVM deletes the socket) and keeps the
directory-shape contract.
