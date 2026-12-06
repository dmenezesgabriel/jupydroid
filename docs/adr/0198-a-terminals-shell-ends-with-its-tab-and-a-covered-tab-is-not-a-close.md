# ADR-0198 — A terminal's shell ends with its tab, and a covered tab is not a close

Status: accepted
Date: 2026-12-06

## Context

A terminal tab's ✕ was only navigation. The entry left the back stack, the composition's attach
was cancelled, the socket closed - and the pty kept running on the server, where
`terminado`'s `NamedTermManager` still listed it and the Running panel still drew its row. The
ledger had verdicted that deliberately (`docs/research/parity-ledger.md`, the `shutdownOnClose`
row): JupyterLab's own default is `false`, and its running list is where a closed tab's session is
found again.

The footprint audit measured what a closed tab actually leaves. Across three cycles of ten opens
and ten closes on `SM-X216B`, the process read 5.1-9.0 MB above the workspace baseline and 60-72
local binders against 27-29, and the Space's server held every shell. The same readings split the
residue: the **Java heap returns to or below the baseline** (15,004 → 17,876 → 14,556 kB in the
third cycle), so the per-tab object graph was already disposed - the pinned
`lifecycle-viewmodel-navigation3:2.10.0` clears an entry's `ViewModelStore` on pop
(`removeViewModelStoreOnPop`, true outside a configuration change). What does not return is native
heap and JIT-compiled code, bytes rather than objects, plus binder nodes.

The references disagree on who owns a shell:

| Reference | On its tab's close |
|---|---|
| `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12` | keeps the session unless `shutdownOnClose` (`packages/terminal/src/widget.ts`'s `dispose`, `tokens.ts`'s default, `terminal-extension/schema/plugin.json`) |
| `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff` | disposes the instance, which shuts its process down (`.../browser/terminalInstance.ts`, `.../browser/terminalProcessManager.ts`'s `_process.shutdown`) |
| `intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` | asks, then terminates the process; "leave running" is the explicit alternative (`plugins/terminal/src/org/jetbrains/plugins/terminal/TerminalTabCloseListener.kt`) |
| `termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4` | the session is killed with its tab (`TermuxActivity.showKillSessionDialog` → `TerminalSession.finishIfRunning` → `SIGKILL`) |
| `vscode-jupyter`, `winlator` | no shell surface |

## Decision drivers

- A tab is the shell's owner here. The Running panel is a diagnostic list, not a session manager the
  user opted into; leaving a pty and its 1,000-frame replay buffer per closed tab on the Space is a
  cost nobody chose.
- A **covered** tab must keep its shell. The server replays the whole session on re-attach
  (`CLOSED-007`), and the detach is what makes switching tabs and backgrounding cheap.
- The end has to run after `ViewModel.clear()` has cancelled `viewModelScope`, or it never runs.
- No new setting, no confirmation: a tab's ✕ is already a deliberate tap, and the panel's ✕ is the
  no-confirmation kill the reference's running list has.

## Options considered

| Option | Pro | Con |
|---|---|---|
| JupyterLab's default: keep the pty | A closed tab's scrollback is recoverable from the panel | Every closed tab keeps a pty and 1,000 frames on the Space; the panel becomes the only reaper |
| End on composition disposal (`DisposableEffect`, the attach flow's `finally`) | One line, nothing new injected | Also fires for a covered tab, killing the shell the replay depends on |
| End from the close gate (`rememberMainAreaCloseGate`) | Visible next to the close | Misses `leaveWorkspace`, which drops entries without going through the gate |
| End from `ViewModel.onCleared`, on the application scope | Fires exactly when the entry leaves the back stack; the platform already distinguishes a config change; matches `EditorViewModel`'s kernel | The scope must be injected, so the screen cannot forget it |

## Decision

`TerminalPaneViewModel.onCleared` asks `TerminalGateway.close(session)` on the injected
application scope (`app/src/main/java/com/jupydroid/app/ui/terminal/TerminalPaneViewModel.kt`). The
application scope is a required constructor parameter, threaded from `AppContainer.applicationScope`
through `terminalEntry` and `TerminalPaneScreen`, because `ViewModel.clear()` cancels
`viewModelScope` before `onCleared` runs - the fact `EditorViewModel` records for its kernel.

A covered tab is untouched by this: its entry stays in the back stack, so nothing clears its
ViewModel, and the attach's cancellation only closes the socket.

The ledger's `shutdownOnClose` row changes from "the tab detaches and the pty runs on" to ending
the shell with the tab - the value VS Code, IntelliJ and Termux default to, and the other value of
JupyterLab's option.

## Consequences

- A Space with no terminal tab open holds no terminal on its server: the Running panel's Terminals
  section is empty, including after a relaunch, and `terminal.closed` is logged once per close.
- A covered tab still answers: the demo runs a command in the shell, covers its tab with the file
  that command wrote, returns, runs another command, and both commands' output and their workspace
  files are there.
- The ten-tab series was run four times each way against this build
  (`scripts/footprint-long-session-driver.sh`, one cycle a run, transcripts skipped), the same
  states every time: ten terminal tabs left the local binder count 18 → 53, 22 → 63, 30 → 71 and
  24 → 61, ten file-editor tabs 30 → 41, 26 → 53, 22 → 46 and 30 → 55, and both kinds left the
  native heap 0.3-2.5 MB above the workspace's while the Java heap came back at or below it in
  seven runs of eight. The panel's terminal list is empty after the terminal closes.
- The nodes are the keyboard's, not the shell's. A heap dump at the same closed state
  (`scripts/read_hprof_binders.py`) holds 96 binder objects after the terminal series against 83
  after the file one, and the difference is the IME's and assist's own: `AssistStructure$SendChannel`
  at 21 against 11, `RemoteInputConnectionImpl` at 12 against 10 and accessibility connections at
  4 against 6, with `android.os.Binder` at 10 and `android.os.BinderProxy` at 52 in both. Those
  follow a field taking focus - ten tabs that take the keyboard once read 11, a terminal's two
  focuses a tab read 21 - and a terminal tab takes two because its field focuses as the tab
  composes and again as a neighbour's close reveals it, where a file tab's focuses only when it is
  tapped. The shell and the object graph are what this decision returns; the nodes beside them are
  the platform's IME connection, which is why the item's row no longer claims PSS back to the
  baseline.
- A new shell host must hand its ViewModel the application scope. The parameter is required so a
  screen cannot silently keep the lifetime bug.
- A closed tab's output is gone. That is the same trade VS Code, IntelliJ and Termux make, and the
  Running panel's ✕ remains the way to end a shell whose tab is open.
