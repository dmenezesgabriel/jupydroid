# JD-114 — A start leaves only the new session in the Space's `run/`

Milestone: `M13` · State: open · Depends on: — · Closes: `GAP-219` |

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

Starting a Space empties its `run/` of everything a killed server left, so the directory holds one
session's files and never grows across starts.

## Demo

On the tablet (`SM-X216B`, the only device with a rootfs):

1. Build and install the APK under test; open the Spaces home.
2. Put a Space's `run/` in the state a killed server leaves: start base, open a notebook so its spare
   kernel and the notebook's kernel write their IPC sockets, then force-stop the app (a kill removes
   nothing). The run directory now holds entries older than the next start.
3. Five starts: each cycle presses Run, opens the notebook, and runs a cell that prints `RUN-AT`, the
   count of entries by kind, and every entry's name and mtime. Cycles alternate a graceful Stop with a
   force-stop, so the next start always has a killed server's files to clear.
4. After every start, no entry in `run/` is older than that start, and the count is the new session's
   own set - the stale sockets, the FIFO and the regular files a kill left are gone.
5. `scripts/check_runtime_freshness.py` over the cycles exits 0 and prints the per-cycle series.

The item is not `shipped` until this has been run on that device, with the screenshots, UI dumps,
`maestro.log`/`logcat` and the cell output kept under the local `evidence/` (ADR-0132), and the
commit body quoting the numbers.

## Who else implements this

Read in the pinned clones; the shipped-rootfs rows are read from the base image the app ships.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12` | ABSENT | — | The extension host never owns the runtime dir; the server and `jupyter_client` do. |
| `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff` | ABSENT | — | Nothing in the editor names the runtime dir. |
| `vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155` | ABSENT | — | Its Python side uses `jupyter_client` and inherits that library's per-file cleanup; it never sweeps a directory. |
| `intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` | ABSENT | — | No runtime-dir housekeeping in the tree. |
| `termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4` | ABSENT | — | A terminal, not a notebook host. |
| `winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40` | ABSENT | — | No notebook runtime. |
| the shipped rootfs (`jupyter_client`, `jupyter_server`) | PARTIAL | `usr/lib/python3.12/site-packages/jupyter_client/connect.py` `cleanup_connection_file`/`cleanup_ipc_files`; `usr/lib/python3.12/site-packages/jupyter_server/serverapp.py` `list_running_servers` | Removes *its own* connection file and IPC sockets on a **graceful** shutdown, and prunes a dead `jpserver-<pid>.json` lazily. A kill leaves everything, and no one sweeps the directory. |

**Count:** 0 of 6 app references implement it; the shipped dependency cleans up only the files it owns
on the graceful path. The housekeeping is the app's, because the app owns the directory a killed
server leaves behind.

## Implementation inventory

### the shipped rootfs

| Concern | Files |
|---|---|
| Connection file written at start | `usr/lib/python3.12/site-packages/jupyter_client/connect.py` |
| IPC sockets named from it | the same file: `ip = os.path.splitext(connection_file)[0] + "-ipc"`, five `-ipc-<port>` sockets |
| The graceful-only cleanup | `connect.py` `cleanup_connection_file`/`cleanup_ipc_files`, called from `jupyter_client/manager.py` on shutdown |
| Lazy pruning of a dead server file | `jupyter_server/serverapp.py` `list_running_servers` |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| How entries are enumerated | `java.io.File.listFiles()` (today) vs `java.nio.file.Files.newDirectoryStream` | `File` reports a non-regular entry as absent, so a clear that folds `delete() || !exists()` answers success and leaves it; `Files` lists every directory entry | `Files.newDirectoryStream`: the clear sees every entry type, and a failure is an exception rather than a silent success |
| How an entry is removed | `File.deleteRecursively()` (today) vs `Files.delete` via the existing `deleteTreeUnlinkingLinks` | `File.deleteRecursively()` silently succeeds on a Unix socket and a FIFO on this platform; `Files.delete` performs the unlink and throws on failure | Reuse `deleteTreeUnlinkingLinks` (`app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeDeletion.kt`): one home for tree deletion, link-safe, and the mechanism the image replacement already trusts |
| Whether success is verified | trust the fold (today) vs list the directory again and fail the start | A start that could not empty `run/` is a start beside stale tokens and dead ports | Verify emptiness and throw with the offending entries: the debug information belongs to the failure |
| Who clears | the server, a startup script, the app | A server-side clear runs after `JUPYTER_RUNTIME_DIR` is in use and needs its own process; the app already owns the Space's writable layout | `SpaceDirs.clearRuntime()` in `JupyterServerLauncher.start`, where ADR-0128 put it |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A clear before every start | `app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt` `clearRuntime()`, called by `JupyterServerLauncher.kt` `prepareWritableDirs` | none sweeps; the rootfs cleans only its own files | present but ineffective: it removes regular files and leaves FIFOs and Unix sockets |
| The measured state | the tablet's `run/` held 361 entries across starts, 356 of them `kernel-*-ipc-*` sockets from killed sessions | — | the defect |

## Deviations

None from a reference: no reference implements the capability.

## Open decisions

None. The mechanism is settled by the measurement above and goes into ADR-0128's amendment; nothing
here needs a new ADR beyond it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | untouched |
| `domain/port` | untouched |
| `data/<mechanism>` | `app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt`; reuses `app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeDeletion.kt` |
| `data/fake` | untouched (no port) |
| `ui/<screen>` | untouched |
| `di/AppContainer` | untouched |
| unit tests | `app/src/test/java/com/jupydroid/app/data/space/SpaceDirsTest.kt` |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/data/space/SpaceRunClearDeviceTest.kt` |
| `.maestro/` flow + `scripts/` driver | the existing notebook-driven tablet flow: `scripts/footprint-runtime-growth-driver.sh`'s cell, plus `scripts/check_runtime_freshness.py` and its test |

## Tasks

- [x] T1 — A start empties `run/` of every entry type: a red instrumented test on the device (a Unix
  socket, a FIFO, a nested directory and a regular file survive today), the `Files`-based clear, a JVM
  test for the socket and the symlink, ADR-0128's amendment, then five starts on the tablet and the
  scripted freshness check.

## Out of scope

- The Space's `tmp/` and its size on screen: `JD-118`.
- The language server that outlives Stop: `JD-119`.
- The Space's runtime files outside `run/` (the image's own `/var/run` link): nothing writes there.
