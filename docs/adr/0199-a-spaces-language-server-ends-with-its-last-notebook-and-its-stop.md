# ADR-0199 — A Space's language server ends with its last notebook, and with the Space's Stop

Status: accepted
Date: 2026-12-06

## Context

`GAP-226` measured what a Space's Stop leaves behind: every one of three cycles' Stop left the
`pylsp` pair (~49.7 MB) running, a 60 s backgrounded Space did not end it either, and only a
force-stop ended it because its pipes closed. `Stop` is the Space's own control and had no
language-server half.

The app owns `pylsp` as a direct stdio process (`StdioLanguageServer`), one per Space, started on the
port's first call. It is not a child of the Space's `jupyter_server`, so stopping that server cannot
end it; the only stop was the app-idle backstop's `stopAll`. Closing a notebook cleared its
`EditorViewModel` and left the process to the backstop.

The references split:

| Reference | What it does |
|---|---|
| `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12` | The LSP adapter connects to `widget.disposed` and its `dispose` unregisters the document; the lsp-extension's Running panel has Shut Down. |
| `intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` | `LspServer` has an explicit start/stop, owned by the project's `LspServerManager`. |
| `vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155` | A controller disposes with its notebook and kernel; the Pylance client itself is a workspace singleton, so it is not a per-notebook process. |

A per-notebook process is not what any of them proves, and one server already serves every document
on a Space.

## Decision

1. `LanguageServerPort.stop(space)` ends that Space's server — `shutdown` then `exit`, the process
   destroyed — and leaves every other Space's server alone. A Space that never started one is a
   no-op, and the next ask starts a fresh process.
2. `LanguageServerClients` counts open clients per Space. `EditorViewModel` opens a count in `init`
   and closes it in `onCleared`, on the application scope (`ViewModel.clear()` cancels
   `viewModelScope` before `onCleared` runs). The close that takes the Space to zero calls
   `stop(space)`.
3. `SpacesViewModel.stop` and `delete` call `stop(spaceWithId(id))`: Stop and Delete are the Space's
   own controls, and Delete must end the process before removing the tree it is standing in.
4. `stopAll` stays for the app-idle backstop, unchanged.
5. A **start is non-cancellable** (`withContext(NonCancellable)` around spawn, handshake and
   register). `NotebookDiagnostics` cancels its previous sync on every state change
   (`collectLatest`); a cancellable start was abandoned after its process was spawned, and the next
   sync spawned another. The demo's first run showed two `pylsp` pairs for one notebook. The start
   now finishes once and registers, and the next sync uses it.

No `didClose` on a notebook's close: `LanguageServerPort.closeDocument` deliberately keeps the
document for a reopened notebook's first sync, and ending the process removes every document anyway.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Poll `ps` and kill every unknown `pylsp` | catches every case | a second, weaker owner; hides the missing lifetime edge |
| One `pylsp` per notebook | matches vscode-jupyter's controller | ~50 MB per notebook, and one server already serves many documents |
| Stop only | smallest | a Space merely left with no notebook keeps the process until app-idle |
| Notebook close only | matches JupyterLab's widget disposal | Stop would still leave a process while a notebook were open |

## Consequences

- A Space with no open notebook holds no `pylsp`; reopening a notebook pays the port's lazy start.
- A covered tab and a second notebook keep the shared server; only the last close ends it.
- A run that outlives its screen is not a client. Its screen's close ends the document sync with
  the server, so the retained run's checkpoint cannot start a fresh `pylsp`; the marks return with
  the screen that adopts the run.
- A Space's Stop ends its `pylsp` and leaves every other Space's server untouched.
- The next ask after a stop respawns lazily, so no feature needs a restart path of its own.
- The file editor's language features must register as a `LanguageServerClients` client when they
  land, or their close will not end a server only they were using.
- The opposite direction — a stopped Space's open notebook respawning `pylsp` on a keystroke — is
  `GAP-035`'s repair (a watch keyed on server existence), not this decision.
- Measurement, three cycles on `SM-X216B` with `scripts/language-server-lifetime-driver.sh`: after
  the run, one `lsp.start` and the pair (2 processes) in `ps`; after the back to the Spaces home,
  0 `pylsp` and 1 `jupyter_server`; after Stop, 0 and 0. One mid-run close read 0 `pylsp` after
  the close and 0 again after the cell's own end, when the retained run's checkpoint landed, with
  `jupyter_server` still up. The driver's `ps` and frames are local evidence, never committed.
- `StdioLanguageServerDeviceTest` is green (`OK (10 tests)`), including
  `stop_endsTheRealPylspProcess`, which reads `/proc` around a real `stop`.
