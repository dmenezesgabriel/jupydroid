# JD-143 — The invariant counterexamples the audits found are proved and fixed

Milestone: `M13.5` · State: open · Depends on: — · Closes: `GAP-233`–`GAP-239`

## Outcome

A Space's Stop and Run can be repeated in one sitting without the app dying or lying about what
is running; a path or an archive entry cannot be used to leave the Space; the history walk writes
the cell on the screen's thread; an idle stop never lands on a cell that just started; and a
notebook carrying a malformed metadata field opens instead of failing.

### Completeness & UX states

This item repairs invariants rather than adding a surface. Each row below is the state a demo
must observe once its task is done.

| Dimension | Expected behavior |
|---|---|
| Loading | `—` (no new surface) |
| Empty (with actionable CTA) | `—` |
| Error (cause + recovery / retry) | A spawn socket that cannot bind is a refusal the runtime logs (`JupydroidSpace`), never a process death; the Space keeps running and the next Stop→Run binds again |
| Success | Stop → Run → Stop → Run keeps the app up, the home showing `Stop Base (base)` after each Run and `Run Base (base)` after each Stop |
| Persisted after kill & relaunch | `—` (nothing new is stored) |
| Layouts & accessibility | `—` (no new control, no new text for TalkBack) |
| Paired follow-up | `—` |

## Demo

Run by the agent on the arm64 tablet (`SM-X216B`), from the home screen, with screenshots and UI
dumps at every screen change under `evidence/<flow-name>/` and `logcat -s JupydroidSpace` captured
beside them. A cell runs, so this is the tablet and not the emulator.

1. Cold start the installed debug build; the home lists `Base`.
2. `Run Base (base)` (or open it) until the home shows `Stop Base (base)`.
3. `Stop Base (base)`; wait for `Run Base (base)`.
4. `Run Base (base)`; wait for `Stop Base (base)`.
5. Repeat 3 and 4 once more: the app is still up and the labels still flip.
6. Open Base, open a notebook, run `print(6 * 7)` and read `42` under the cell — the interpreter
   answered, so the second start really served.
7. `adb logcat -d -s JupydroidSpace AndroidRuntime | grep -E "Address already in use|FATAL"` is
   empty, and the app's pid is the same one the flow started with.

The durable form is `.maestro/space-stop-run-twice.yaml`, which the last task's commit runs. Every
task before it names the flow that closes it in its own commit body.

## Who else implements this

The seven counterexamples are in mechanisms this app owns: a process-wide Android abstract socket
(ADR-0183), a server lifecycle it drives, a workspace inside the rootfs, an archive extractor, and
Compose text state. No reference carries the same mechanism, so for each task the question is not
"copy it" but "what does the nearest reference do about the same class of failure, and does its
answer survive our platform". The rows are ABSENT where a reference has no equivalent, which is
evidence in its own right.

| Task | Reference that answers it | What it does | Entry point |
|---|---|---|---|
| T1 socket | `winlator@fb66541b93` | Container lifecycle is a service that owns its native process; nothing binds a process-wide name, so there is no rebind to get wrong | `app/app/src/main/java/com/winlator/core/FileUtils.java` |
| T1 socket | `termux-app@3df69d1da1` | The service kills its execution commands on `ACTION_STOP_SERVICE` and `onDestroy`, and states that a killed process must not be restarted automatically | `app/src/main/java/com/termux/app/TermuxService.java` |
| T2 stop | `termux-app@3df69d1da1` | Stop is synchronous work on the service's own thread before the service is gone | `TermuxService.java:141-176,224` |
| T2 stop | `jupyterlab@7f0e690680` | `SessionManager.stopIfNeeded` stops only the session holding the path; the server's own shutdown is the server's | `packages/services/src/session/manager.ts` |
| T3 metadata | `jupyterlab@7f0e690680` | `defaultKernelLanguage` reads `info?.name ?? ''` and never validates it, so a malformed value does not stop the document opening | `packages/notebook/src/model.ts:235-237` |
| T4 idle stop | `jupyterlab@7f0e690680` | Nothing: the reference server keeps running; its idle stop is the shipped `jupyter_server`'s own | `—` |
| T5 paths | `jupyterlab@7f0e690680` | The frontend passes a path to the server; containment is the server's (`fileio.py`), not the model's | `packages/filebrowser/src/model.ts:53-68` |
| T6 archive | `winlator@fb66541b93` | Deletion checks `isSymlink` before walking, so a link is removed as a link | `FileUtils.java:110-117,158` |
| T7 history | `jupyterlab@7f0e690680` | The walk calls `updateEditor`, which runs on the frontend's own thread because the editor is the frontend's | `packages/notebook/src/history.ts:213-232` |

**Count: 0 of 7 implement the mechanism; 6 of 7 answer the class of failure.** The mechanisms are
ours (a socket the platform owns, a server the app starts, a workspace inside a rootfs). What the
references give is the discipline: one owner, a stop that finishes before it reports, and a read
that does not throw on data it did not write. That is what each task adopts.

`jupyter_server` itself is not a clone in `reference/`; the copy that answers for it is the one in
the shipped image (a path inside the rootfs), and `fileio.py` is where T5's containment already
comes from.

## Implementation inventory

The files an executing session actually opens, per task. No task needs a file outside this list.

### T1 — a held spawn socket is a refusal, not a process death

| Concern | Files |
|---|---|
| Domain model | `app/src/main/java/com/jupydroid/app/domain/model/Space.kt` (the id the name is built from) |
| Port | `app/src/main/java/com/jupydroid/app/domain/port/SiblingProotLauncher.kt` |
| Adapter | `app/src/main/java/com/jupydroid/app/data/space/SocketProotLauncherService.kt`, `.../SiblingSpawnSession.kt`, `.../AndroidBaseSpace.kt:92-99` |
| Composition | `.../JupydroidApplication.kt` (`spaceServers` is built once per process) |
| Runtime evidence | GAP-233's stack in `docs/architecture.md:2573-2599`: the bind is a default argument and the throw reaches `running.collect` |

### T2 — a stop is final

`.../data/space/SpaceServer.kt:67-145`, `.../data/space/JupyterServerLauncher.kt:142-175`,
`.../data/space/JupyterSpaceServers.kt`. Tests: `app/src/test/.../data/space/SpaceServerTest.kt`,
`JupyterServerLauncherStopTest.kt`.

### T3 — a metadata field is read as a primitive

`app/src/main/java/com/jupydroid/app/domain/model/Notebook.kt:92-129`;
`app/src/test/.../data/disk/NotebookIsItsFileTest.kt`, `NotebookRoundTripTest.kt`.
Reference: `jupyterlab@7f0e690680 packages/notebook/src/model.ts:235-237`.

### T4 — an idle stop re-reads the count

`app/src/main/java/com/jupydroid/app/data/space/IdleServerStopper.kt`;
`app/src/test/.../data/space/IdleServerStopperTest.kt`.

### T5 — a link is addressed, not resolved

`app/src/main/java/com/jupydroid/app/data/disk/WorkspaceRoot.kt`; consumers
`DiskWorkspaceFiles.kt`, `DiskWorkspaceRepository.kt`, `DiskDocumentCheckpoints.kt`,
`DiskRecentDocumentsRepository.kt`; contract `domain/port/WorkspaceRepositoryContract.kt:105-121`.
Tests: new `app/src/test/.../data/disk/WorkspaceRootTest.kt`, plus `DiskWorkspaceFilesTest.kt`.

### T6 — an archive's link cannot carry a later entry out

`app/src/main/java/com/jupydroid/app/data/space/TarEntryWriter.kt`, `TarZstdExtractor.kt`;
`app/src/test/.../data/space/TarZstdExtractorTest.kt` and whatever test drives
`TarEntryWriter` today. The measured shape of the shipped payloads (below) is the acceptance test
the guard must not break.

### T7 — the history write is main-confined

`app/src/main/java/com/jupydroid/app/ui/editor/NotebookHistory.kt:28-42,160-200`,
`.../ui/editor/NotebookKernel.kt:197`, `.../ui/editor/FocusedCellInput.kt:108-123`;
`app/src/test/.../ui/editor/NotebookHistoryTest.kt`. ADR-0185 is the confinement rule.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| T1 close | `AutoCloseable.close()` returning at once (ours) | leaves the accept loop and the name behind; the next bind is fatal | `close` suspends until the loop has ended; the owner awaits it before anything may bind the name. A name is the process's, so one owner and a finished close is the mechanism, not a retry |
| T1 bind failure | throw (ours) / retry for ever / refuse and log | a throw kills the process; an unbounded retry hides a stuck name | refuse, log through `SpaceLifecycleLog.failed`, and let the Space run without a spawn point until the next start; the owner closes the previous service first, which is what makes the rebind land |
| T2 exit report | watcher reports whenever the process is gone (ours) | a watcher from start N can report over start N+1 | the watcher carries its generation and drops a stale report; the stop reports Stopped itself, under the start's lock |
| T3 malformed metadata | throw (ours) / open with the field ignored (JupyterLab) | a hand-edited or other-tool file is common enough to keep | open, field null: `(… as? JsonPrimitive)?.contentOrNull`. The notebook is not the app's to reject |
| T5 containment | canonicalise the final component (ours) / canonicalise the parent chain | canonicalising the last link refuses to address the link itself, and a delete then has no path | parent chain canonical, final component as named; `freeNameIn` asks `isPresent` so a dangling link still holds its name |
| T6 link target | create whatever the archive says (ours) / canonicalise every entry (ADR-0012 forbids it) | canonicalising rejects the loader link the image is built with | absolute targets are guest-rooted (proot resolves them inside the Space), relative targets are resolved lexically and refused when they climb out, and every entry's parent chain must canonicalise inside the root |
| T7 write | on the walk's IO scope (ours) / inside the monitor on the screen's thread | moving it out of the monitor re-opens the generation race | dispatch the commit to the screen dispatcher, keep the generation check and the write one step under the monitor (ADR-0185) |

## Gap analysis — what we already have vs the references

| Concern | Ours today | Reference | Gap |
|---|---|---|---|
| Spawn socket lifetime | `listenIn` binds as a default argument and `close` returns before the accept loop ends | Termux stops its work synchronously before the service is gone | present but partial: no owner, no finished close |
| Stop reporting | the exit watcher reports, with no generation | Termux's stop is the stop | present but partial |
| Malformed metadata | `jsonPrimitive` throws; the editor shows the error | JupyterLab reads `?.name ?? ''` | present but wrong: the reference opens |
| Idle stop | one read of the count before the grace | the reference server keeps running | present and partial: the window is real |
| Path containment | canonical final component | the server's `fileio.py` joins, does not resolve | present but wrong for links |
| Archive links | target written verbatim | Winlator deletes a link as a link | present and wrong |
| History write | IO scope | the frontend's own thread | present and wrong |

## Deviations

- T6 does **not** canonicalise every entry: ADR-0012's ordering and the loader link both depend on a
  lexical resolve. The guard is narrower on purpose and its acceptance is measured against the
  shipped payloads (below).
- T5 leaves a **read** through an in-workspace link following that link (today's behaviour, and the
  server's): the item addresses the link, not what is behind it.

**Measured: the shipped payloads' symlinks** (`zstd -d -c <archive> | tar -tv | grep '^l'`):

| Archive | Links | Absolute | Relative | Relative targets escaping the root |
|---|---|---|---|---|
| `app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst` | 513 | 307 (`bin/cat -> /bin/busybox`) | 206 | 0 |
| `app/src/main/assets/spaces/gnu/gnu-arm64-v8a.tzst` | 1072 | 0 | 1072 | 0 |

So the guard must accept absolute targets (they are guest-rooted) and must not reject a relative one
merely for climbing: it rejects only one that leaves the root. Both shipped archives pass it.

## Open decisions

- **T1's wake.** Linux does not wake a thread blocked in `accept()` when another thread closes the
  socket: the fd is closed but the blocked call keeps its reference, so the name stays bound. The
  repair therefore wakes the loop (a self-connection to the abstract name) before joining it. This is
  measured on the device first, red, and the measurement goes in the commit body; if the device shows
  a close that does free the name without a wake, the wake is dropped and the measurement says why.
- **T2's spare cancellation.** Whether `Deferred.cancel` is enough to end a spare kernel, or the
  kernel needs its own shutdown, is read off `OkHttpKernelLifecycle.startBareKernel` in the task.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `Notebook.kt` (T3) |
| `domain/port` | — |
| `data/<mechanism>` | `SocketProotLauncherService.kt` (T1), `SpaceServer.kt` (T2), `WorkspaceRoot.kt` (T5), `TarEntryWriter.kt` (T6), `IdleServerStopper.kt` (T4) |
| `data/fake` | — (no port changes) |
| `ui/<screen>` | `NotebookHistory.kt` (T7) |
| `di/AppContainer` | — |
| unit tests | `SpaceSpawnSocketsTest.kt`, `SpaceServerTest.kt`, `NotebookIsItsFileTest.kt`, `IdleServerStopperTest.kt`, `WorkspaceRootTest.kt`, `TarEntryWriterTest.kt`, `NotebookHistoryTest.kt` |
| instrumented tests | `SpawnSocketBindingDeviceTest.kt` (T1) |
| `.maestro/` flow + `scripts/` driver | `space-stop-run-twice.yaml`, run through `scripts/maestro-run.sh` |

## Tasks

- [x] T1 — A held spawn socket is a refusal and a finished close, never a process death
      (`GAP-233`). Red: the instrumented rebind after a close; the JVM collector ordering and
      refusal. Green: `SpaceSpawnSockets` owns one socket per running Space, `listenIn` binds
      explicitly, `close` joins the accept loop, a refusal is logged and returned.
- [x] T2 — A stop is final: it cancels the spare, waits for the exit and reports Stopped once
      (`GAP-234`). Red: `SpaceServerTest` stop→start reports `[true,false,true]`; a stopped
      server's spare is gone.
- [x] T3 — A metadata string is read as a primitive, so a malformed file opens (`GAP-239`).
- [x] T4 — An idle stop re-reads the count after the grace and stops only on zero (`GAP-238`).
- [x] T5 — A path is contained by its parent chain, and a dangling link holds its name (`GAP-235`).
      Red: a link out of the workspace refused by a delete and a rename, and a dangling link read as
      a free name. Green: `fileAt` names an entry (parent chain canonical, final component as
      named), `servedAt` keeps every read, write, listing and watch refused through a link that
      leaves, `freeNameIn` asks `isPresent`, and the search declines a refused entry
      (ADR-0206).
- [x] T6 — An archive's symlink cannot carry a later entry out of the Space (`GAP-236`).
      Red: `carrier -> /srv/http` then `carrier/payload` is written outside the Space, and an
      absolute or leftover carrier is what the guard reads. Green: `ArchiveContainment` refuses a
      relative link target that leaves the root and any entry whose parent chain does, while an
      absolute target and a climbing-but-inside one stay legal (ADR-0207).
- [x] T7 — The history walk writes the cell on the screen's thread (`GAP-237`). Red:
      `theEntryReachesTheCellOnTheScreensThread` read `expected:<the-screen> but was:<the-walk>`.
      Green: `commit` dispatches to the screen's dispatcher and the generation check, the marker and
      the write stay one step under the monitor (ADR-0208).

## Out of scope

- The five other `GAP` entries beside this milestone (`GAP-240`–`GAP-243`) keep their own items.
- Read confinement through an in-workspace link (stated under Deviations).
- The parity ledger rows: no reference implements these mechanisms.
