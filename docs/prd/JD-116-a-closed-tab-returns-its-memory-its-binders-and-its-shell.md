# JD-116 — A closed tab returns its memory, its binders and its shell

Milestone: `M13` · State: in-progress · Depends on: — · Closes: GAP-222

## Outcome

Closing a terminal tab ends the shell that tab was holding, so a Space with no terminal tab open
holds no terminal on its server.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | No new surface. The tab's ✕ is the same control it is today, and the close is immediate. |
| Empty (with actionable CTA) | The Running panel's Terminals section lists no row once the last tab is closed; its `Shut Down All` is disabled (`bulkEnabled = shells.isNotEmpty()`), and the Open Tabs section is where a person mints a new shell (`New Terminal` in the launcher). |
| Error (cause + recovery / retry) | A refused DELETE is not surfaced, as the port already states: a 404 is "gone", which is what was asked (`TerminalGateway.close`). The tab is gone whether or not the server answered; a shell that survives a refused close exits on its own or is ended from the panel's ✕. |
| Success | The tab disappears, the shell is ended on the server, and the panel's Terminal row is gone at the next poll (≤ 10 s, the reference's own cadence). |
| Persisted after kill & relaunch | The end is server-side: after a relaunch the panel still lists no row. A tab that was merely *covered* (another tab on top) is not a close: its shell lives, its socket re-attaches, and the shell's scrollback replays (`CLOSED-007`). |
| Layouts & accessibility | No new control. The tab ✕ keeps its 48 dp press area (ADR-0142); the panel rows keep the labels they have (`Shut Down: terminals/<name>`). Phone (one-pane) and tablet (two-pane) draw the same strip. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

1. Cold start into the base Space on `SM-X216B`, `New Launcher` → `Terminal`; run `echo first-shell`.
2. Open a second terminal tab; run `echo second-shell` in it. (The first is now *covered*.)
3. Switch back to the first tab: its shell is still there and answers `echo still-here` — a covered
   tab is not a close.
4. Close both tabs with their ✕.
5. Open `Sessions and Tabs`: the Terminals section holds no `Shut Down: terminals/<n>` row, and the
   Open Tabs section holds no Terminal row.
6. Kill and relaunch the app, enter the Space, open the panel again: still no Terminal rows.
7. The three-cycle meminfo series (`scripts/footprint-long-session-driver.sh`) is read beside the
   frames: the Java heap and object counts return to the workspace baseline, and the shell count
   returns to zero.

## Who else implements this

Verified by reading the pinned clones under `reference/research_repos/` (SHAs in
[`../README.md`](../README.md)).

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | PARTIAL (setting, default off) | `packages/terminal/src/widget.ts` (`dispose`), `packages/terminal/src/tokens.ts` (`shutdownOnClose: false`), `packages/terminal-extension/schema/plugin.json`, `packages/terminal-extension/src/index.ts` (`terminal:shut-down`) | A close disposes the widget and leaves the session running unless `shutdownOnClose` is on; `terminal:shut-down` is the explicit kill. |
| `vscode` | FULL | `src/vs/workbench/contrib/terminal/browser/terminalInstance.ts` (`dispose` → `this._processManager.dispose()`), `.../terminalProcessManager.ts` (`_process.shutdown(immediate)`) | The terminal *is* the process: disposing the instance shuts the process down. |
| `vscode-jupyter` | ABSENT | — | No terminal tabs; its retention shape is the notebook controller (a kernel, not a shell). |
| `intellij-community` | FULL | `plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalTabCloseListener.kt` | Closing a tab runs the terminate-process dialog; "leave running" is the explicit alternative, so the default ends the shell. |
| `termux-app` | FULL | `app/src/main/java/com/termux/app/TermuxActivity.java` (`showKillSessionDialog` → `finishIfRunning`), `terminal-emulator/src/main/java/com/termux/terminal/TerminalSession.java` (`finishIfRunning` → `SIGKILL`), `app/src/main/java/com/termux/app/TermuxService.java` (`killAllTermuxExecutionCommands`) | A session is killed when its tab is; the service holds the sessions and kills what is left when it goes. |
| `winlator` | ABSENT | — | No shell surface. |
| the shipped rootfs | PARTIAL (the wire offers it) | `usr/lib/python3.12/site-packages/terminado/management.py` (`PtyWithClients.read_buffer` `deque(maxlen=1000)`, `NamedTermManager.terminate`, `on_eof`), `jupyter_server_terminals/app.py` (`DELETE api/terminals/<name>`) | A pty and its 1,000-frame replay buffer live until the name is deleted or the pty exits; nothing reaps an idle shell. |

**Count:** 3 of 7 end the shell when its tab closes, 1 keeps it by default, 1 offers it as a setting
away from its default, 2 have no shell. The split is real and is the decision this item makes:
VS Code, IntelliJ and Termux treat the tab as the shell's owner; JupyterLab treats the server as the
owner and the tab as a view.

## Implementation inventory

### jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12

| Concern | Files |
|---|---|
| Domain model | `packages/terminal/src/tokens.ts` (`ITerminal`, `shutdownOnClose`) |
| Port / protocol | `packages/services/src/terminal/manager.ts` (`shutdown`, `shutdownAll`, `running`) |
| Adapter | `packages/services/src/terminal/default.ts` |
| UI entry point | `packages/terminal/src/widget.ts` (`dispose`), `packages/terminal-extension/src/index.ts` (`terminal:shut-down`, `terminal:shutdown-all`) |
| Persisted state | `packages/terminal-extension/schema/plugin.json` (`shutdownOnClose`) |
| Empty / error / loading states | `packages/terminal-extension/src/index.ts` (shutdown is `manager.shutdown(name)`, a promise) |
| Accessibility specifics | — |
| Edge cases it handles | `dispose` checks `!this.session.isDisposed` before shutting down; a failed shutdown only logs. |

### vscode@3f3380c668d07649b953eb8278354b2f263ea6ff

| Concern | Files |
|---|---|
| Domain model | `src/vs/workbench/contrib/terminal/common/terminal.ts` (`ITerminalInstance`) |
| Port / protocol | `src/vs/workbench/contrib/terminal/browser/terminalProcessManager.ts` (`shutdown`) |
| Adapter | `src/vs/workbench/contrib/terminal/browser/terminalInstance.ts` (`dispose`) |
| UI entry point | `src/vs/workbench/contrib/terminal/browser/terminalActions.ts` (`workbench.action.terminal.kill`) |
| Persisted state | `terminal.integrated.enablePersistentSessions` (a *detach* on window close, not on tab close) |
| Empty / error / loading states | — |
| Accessibility specifics | — |
| Edge cases it handles | A process already exited is not killed twice; the pty host owns the kill. |

### intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5

| Concern | Files |
|---|---|
| Domain model | `plugins/terminal/src/org/jetbrains/plugins/terminal/session/impl/TerminalSession.kt` |
| Port / protocol | `plugins/terminal/backend` (the pty backend) |
| Adapter | `plugins/terminal/src/org/jetbrains/plugins/terminal/session/impl/TerminalSession.kt` |
| UI entry point | `plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalTabCloseListener.kt` |
| Persisted state | `plugins/terminal/src/org/jetbrains/plugins/terminal/settings/impl/TerminalSessionPersistedTab.kt` (the *tab*, restored without its process) |
| Empty / error / loading states | The close dialog's three results (`CAN_CLOSE_SILENTLY`, `SHOULD_ASK_CONFIRMATION`, cancelled) |
| Accessibility specifics | — |
| Edge cases it handles | Closing while a command runs asks first; project close and exit skip the ask. |

### termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4

| Concern | Files |
|---|---|
| Domain model | `terminal-emulator/src/main/java/com/termux/terminal/TerminalSession.java` |
| Port / protocol | `app/src/main/java/com/termux/app/TermuxService.java` |
| Adapter | `app/src/main/java/com/termux/app/TermuxService.java` (`TermuxSession`) |
| UI entry point | `app/src/main/java/com/termux/app/TermuxActivity.java` (session list + kill dialog) |
| Persisted state | — (a session does not survive the service) |
| Empty / error / loading states | A session whose process exited stays visible until the user closes it; the service stops when the last one goes. |
| Accessibility specifics | — |
| Edge cases it handles | `finishIfRunning` is a no-op for a dead process (`isRunning`), and `SIGKILL` is the forced half. |

**Where they disagree:** JupyterLab's default (keep the session, move it to the running list) is the
model this app adopted (`docs/research/parity-ledger.md`'s `shutdownOnClose` row). VS Code,
IntelliJ and Termux make the tab the owner. The measured residue (below) is the evidence that picks
the second model here.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| A tab close's effect on the shell | jupyterlab → keep by default, kill on request; vscode/intellij/termux → end it with the tab | Keeping it is the only reason a shell can be reopened after its tab goes; ending it is the only way a closed tab returns what it held | **End it.** A closed tab is the user saying they are done with that shell; the shell costs a pty and a 1,000-frame replay buffer on the Space for as long as it lives, and the Running panel is a session list, not a lifecycle the user opted into. |
| What "the tab closed" means | composition disposal (`DisposableEffect`, `repeatOnLifecycle` cancel) vs entry disposal (`ViewModelStore.clear`) | Composition disposal also happens on a *covered* tab, where the shell must stay | **Entry disposal**, reached from `ViewModel.onCleared`. A covered tab's entry stays in the back stack, so its ViewModel is not cleared; a closed tab's is removed, so it is. It is also the fact `EditorViewModel.onCleared` already uses for its kernel. |
| Where the close is launched | `viewModelScope` vs the application scope | `ViewModel.clear()` cancels `viewModelScope` before calling `onCleared`, so a close launched there would never run | **Application scope**, injected, `EditorViewModel`'s own pattern. |
| The Running panel's freshness | the 10 s poll vs a new end signal | A poll leaves a stale row for up to 10 s; a new signal is a second path for a fact the server already owns | **The poll.** The reference polls on the same cadence, and the shell's end is the server's list's to report. |
| An explicit "keep the session" setting | jupyterlab's `shutdownOnClose` setting | A setting is a second behaviour to test and no one asked for it; the panel's ✕ still ends a shell on demand | **None.** The reference's *default* is what we are changing; the setting's other value is already the panel's ✕. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The shell ends when its tab closes | absent: `MainAreaTabs.kt`'s `closeMainAreaTab` removes the key, and `TerminalPaneViewModel` has no `onCleared` — the pty runs on | `vscode@3f3380c6 src/vs/workbench/contrib/terminal/browser/terminalInstance.ts` (`dispose` → process shutdown) | **absent.** The item's defect. |
| The per-tab state is disposed | present: `lifecycle-viewmodel-navigation3:2.10.0` clears the entry's `ViewModelStore` on pop (`removeViewModelStoreOnPop` = `!activity.isChangingConfigurations`), so the emulator, its 1,000-row transcript and the pane's Compose state go with it | intellij `Disposer` | none. The audit's phrase "nothing disposes the per-tab state" is **not** what the reading shows: the Java heap after close is at or below the workspace baseline. |
| A covered tab keeps its shell | present: `TerminalPaneScreen.KeepTheShellAttached` cancels `attach` at `CREATED`, and the `finally` drops only the socket | jupyterlab's `shutdownOnClose: false` | none. This half must survive T2, which is why the seam is `onCleared` and not composition disposal. |
| The Running panel drops the row | present once the shell is gone: the panel polls `GET api/terminals` (`RunningSidePanel`'s `Poll{interval: 10s, standby: 'when-hidden'}`) | jupyterlab `running-extension` | present, could not act before because the shell never ended. |
| The memory and binder residue | **unexplained**: PSS +5–9 MB after ten closes, of which Java heap is at baseline, native +4 MB and code +3.5 MB; local binders 27–29 → 60 | — | T1 attributes it before any repair is designed. |

## Deviations

- **No "leave running" choice and no confirmation.** IntelliJ asks before killing a tab with a live
  process, and JupyterLab offers `shutdownOnClose`; both are desktop affordances this app has no
  place for. A tab's ✕ is already a deliberate tap, and the panel's ✕ remains the no-confirmation
  kill the reference's own running list has.
- **The tab's close is not undoable.** JupyterLab's kept session is the only way back to a closed
  tab's output; here the output goes with the tab, as it does in VS Code and Termux.

## Open decisions

1. **What the memory clause is measured by.** The audit's number is PSS, but the same evidence shows
   the Java heap (the objects) returning to baseline. T1 must say whether the native/code growth is
   an object the app holds or the platform's high-water; if it is the latter, the row's metric is
   "live objects and shells return, and no cycle grows the residue", recorded in the ADR, not a PSS
   target no code can reach.
2. **What the +3 local binders per open are.** T1 isolates a terminal tab against a file-editor tab
   (both own a `BasicTextField`); if the terminals are the source, the object is found and released;
   if both are, it is the platform's input path and the ADR records it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | `app/src/main/java/com/jupydroid/app/domain/port/TerminalGateway.kt` (unchanged; `close` already exists) |
| `data/<mechanism>` | — (`ActivityTrackedTerminalGateway` already counts a close) |
| `data/fake` | `app/src/main/java/com/jupydroid/app/data/fake/FakeTerminalGateway.kt` (its `close` is the observation) |
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/ui/terminal/TerminalPaneViewModel.kt`; `app/src/main/java/com/jupydroid/app/Terminal.kt` (the scope handed in) |
| `di/AppContainer` | `app/src/main/java/com/jupydroid/app/di/AppContainer.kt` (`applicationScope` already exists) |
| unit tests | `app/src/test/java/com/jupydroid/app/ui/terminal/TerminalPaneViewModelTest.kt` (or the close test beside the scrollback tests) |
| instrumented tests | only if a control changes; it does not |
| `.maestro/` flow + `scripts/` driver | `.maestro/closed-tab-ends-its-shell.yaml` + `scripts/closed-tab-ends-shell-driver.sh` |

## Tasks

- [ ] T1 — Attribute the residue on `SM-X216B`: the long-session series, then a terminal tab against
      a file-editor tab for the binder/native growth, and a heap-dump instance count after a close.
      Measurement only; the readings go in the commit body.
- [ ] T2 — A closed terminal tab ends its shell: `TerminalPaneViewModel` takes the application scope
      and closes the session in `onCleared`; red first on a recording fake and a cleared
      `ViewModelStore`, plus the covered-tab case (its live ViewModel closes nothing).
- [ ] T3 — Record or repair what T1 attributes: an app-held object is released red-first; platform
      high-water is stated in the ADR and the backlog row's metric is corrected to it.
- [ ] T4 — The demo on `SM-X216B`, the Maestro flow and driver with their frames, the ledger's
      `shutdownOnClose` row and its walk (the "a tab ✕ is only navigation" paragraph) amended, the
      ADR written, the PRD deleted and the row shipped.

## Out of scope

- The language server's lifetime on Stop (`JD-119`, `GAP-226`) and a notebook kernel's close, which
  `EditorViewModel.onCleared` already owns.
- A per-terminal "keep the session" setting, or a confirmation dialog on close.
- Making PSS fall by forcing a collection or trimming the heap: a measurement, not a product change.
