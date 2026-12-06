# JD-119 — A Space's language server ends with its last notebook, and Stop leaves none behind

Milestone: `M13` · State: open · Depends on: — · Closes: `GAP-226` |

> Delete this file when the item ships — its durable residue is an ADR and the code comments
> ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

After a Space is stopped, or after the last notebook open on it is closed, no `pylsp` process the
app started for that Space is still running; the next language-server ask starts a fresh one.

### Completeness & UX states

The item adds no visible control. The states are the process lifetime behind the existing Stop:

| Dimension | Expected behavior |
|---|---|
| Loading | The first ask after a stop spawns a fresh `pylsp`; nothing on screen changes while it starts. |
| Empty (with actionable CTA) | A Space with no open notebook holds no `pylsp`; opening a notebook and asking again starts one. |
| Error (cause + recovery / retry) | A server that ignores `shutdown`/`exit` is destroyed after the port's grace; the next ask respawns it. |
| Success | `ps -A` shows no `pylsp` under the Space's root after Stop, and after the last notebook closes. |
| Persisted after kill & relaunch | No state: a relaunch starts no server until asked. |
| Layouts & accessibility | No new surface; Stop already has its own accessible name (`Stop Base (base)`). |
| Paired follow-up | `GAP-035` owns the opposite direction (a stopped Space's open notebook must not respawn `pylsp` on a keystroke). |

## Demo

On the arm64 tablet (`SM-X216B`), three cycles, each from a cold app start:

1. Run Base, open `Real Kernel.ipynb`, run its cell, wait for the real diagnostic. `ps -A` shows
   the Space's `pylsp` (the process the item is about).
2. Press back to the Spaces home. The notebook's last close ends `pylsp`: `ps` shows no `pylsp`
   under base, while `jupyter_server` is still alive. This is the notebook-lifetime half.
3. Tap `Stop Base (base)`. `ps` shows neither server nor `pylsp`. Tick the cycle.
4. Repeat 1–3 twice more. Capture a screenshot and a UI dump at every step that changes the screen;
   read the screenshots as well as the dumps.

Evidence is local under `evidence/<step>/` and never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

**Known shape of the flow:** reaching the Spaces home to press Stop already clears the notebook, so
by the time Stop runs the notebook half has ended `pylsp`. The flow therefore proves the notebook
half directly and the *end state* after three Stops; the Stop code path itself is held by
`SpacesViewModelTest` and by `StdioLanguageServerDeviceTest` reading `/proc` around a real
`LanguageServerPort.stop`.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12` | FULL | `packages/lsp/src/adapters/adapter.ts`, `packages/lsp-extension/src/index.ts` | The adapter connects to `widget.disposed`, and its `dispose` unregisters the document and disposes the virtual document; the Running panel's Shut Down disconnects a server. |
| `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff` | PARTIAL | `src/vs/workbench/api/common/extHostLanguageFeatures.ts` (client lifetime) | A language client belongs to the extension host/document scope and ends with it; the notebook chrome is not this repo's. |
| `vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155` | PARTIAL | `src/notebooks/controllers/vscodeNotebookController.ts`, `src/standalone/executionAnalysis/pylance.ts` | A controller disposes with its notebook and its kernel; the Pylance client itself is a workspace singleton, so this reference does **not** prove a per-notebook LSP process. |
| `intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5` | FULL | `platform/lsp/src/api/LspServerManager.kt`, `platform/lsp/src/api/LspServer.kt` | `LspServer` has an explicit start/stop lifecycle owned by the project's manager, and project disposal ends its servers. |
| `termux-app@3df69d1da197dd9bd71a3bafd902dffd720576b4` | ABSENT | — | A terminal, no language server. |
| `winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40` | ABSENT | — | Container lifecycle, no language server. |
| the shipped rootfs | N/A (ships the binary) | `usr/bin/pylsp` | Ships `pylsp`; the lifetime of the process belongs to the app that starts it. |

**Count:** 3 of 7 implement a language-server lifetime (JupyterLab and IntelliJ fully; vscode-jupyter only at controller level). The app owns its own `pylsp` process, so the JupyterLab/IntelliJ shape — the document's owner ends the server — is the one to follow; a per-notebook process is not required by any reference.

## Implementation inventory

### jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12

| Concern | Files |
|---|---|
| Domain model | `packages/lsp/src/tokens.ts` (`ILSPConnection`, `ILSPDocumentConnectionManager`) |
| Port / protocol | `packages/lsp/src/connection.ts` |
| Adapter | `packages/lsp/src/adapters/adapter.ts` (`widget.disposed.connect(this.dispose, this)`, `dispose()` → `disconnect()` → `unregisterDocument`) |
| UI entry point | `packages/lsp-extension/src/index.ts` (`RunningLanguageServer.shutdown`, `shutdownAll`) |
| Edge cases it handles | A connection closed by the server disposes the adapter; a document closed by its widget disconnects the virtual document. |

### intellij-community@406a27a8da071c59b052719fe6f1208c613e96b5

| Concern | Files |
|---|---|
| Domain model | `platform/lsp/src/api/LspServer.kt` (`start`/`stop`), `LspServerState.kt` |
| Port / protocol | `platform/lsp/src/api/Lsp4jServerWrapper.kt` |
| Adapter | `platform/lsp/src/api/LspServerManager.kt` |
| UI entry point | `platform/lsp/src/api/lsWidget/LspServerWidgetItem.kt` |
| Edge cases it handles | A stopped server is restarted on the next demand; the manager owns the process, not the editor. |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Process scope | JupyterLab: one connection per document, server shared by the Jupyter server; IntelliJ: one manager per project; vscode-jupyter: controller per notebook, client singleton | Per-notebook processes multiply ~50 MB; one per Space reuses the server across notebooks | **One `pylsp` per Space** — the existing `ServerPool` and the port's own docstring; the lifetime event is the last client closing, not an individual notebook. |
| Who ends it | JupyterLab: widget disposal + explicit Shut Down; IntelliJ: project disposal | A reaper that polls `ps` hides the ownership bug | **The last notebook close and the Space's Stop** — the two ways the Space's users go away. |
| Stop scope | Stop one Space vs all | Stopping base must not end Thesis's server | **Per Space** (`LanguageServerPort.stop(space)`); `stopAll` stays for the app-idle backstop. |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| Process start | `StdioLanguageServer.ServerPool` starts lazily per Space | `jupyterlab@7f0e… packages/lsp/src/connection_manager.ts` | Present. |
| App-idle stop | `AppContainer.idleServerStopper` → `languageServer.stopAll()` | `jupyterlab@7f0e… packages/lsp-extension/src/index.ts` | Present, but only on app background. |
| Space Stop | `SpacesViewModel.stop` calls only `spaceServers.stop` | `intellij@406a… platform/lsp/src/api/LspServerManager.kt` | **Absent** — `GAP-226`. |
| Notebook close | `EditorViewModel.onCleared` closes the kernel only | `jupyterlab@7f0e… packages/lsp/src/adapters/adapter.ts` | **Absent** — the server outlives every notebook until app-idle. |
| Per-Space stop | — | `intellij@406a… LspServer.stop` | **Absent** — the port has only `stopAll`. |

## Deviations

- The language server is an app-owned subprocess, not a Jupyter-server extension. Its process dies
  with the app, so the item ends it explicitly; a server-side idle mechanism is not available here.
- No per-notebook process: the server serves many documents and the app's port is one per Space.
- No `didClose` on notebook close: `LanguageServerPort.closeDocument` deliberately keeps the
  document for a reopened notebook's first sync (`app/src/main/java/com/jupydroid/app/domain/port/LanguageServerPort.kt`).
  Ending the process is the item's claim.

## Open decisions

None. The one a reader may raise — "why not poll and kill every `pylsp` the app does not know?"
— is rejected because the process owner is known at the moment it is created; a reaper would be a
second, weaker owner.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `app/src/main/java/com/jupydroid/app/domain/model/LanguageServerClients.kt` (new) |
| `domain/port` | `app/src/main/java/com/jupydroid/app/domain/port/LanguageServerPort.kt` (`stop(space)`) |
| `data/<mechanism>` | `app/src/main/java/com/jupydroid/app/data/space/StdioLanguageServer.kt` (`stop`, `ServerPool.remove`) |
| `data/fake` | `app/src/main/java/com/jupydroid/app/data/fake/FakeLanguageServerPort.kt` (`stoppedSpaces`) |
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/ui/editor/EditorViewModel.kt`, `EditorScreen.kt`, `app/src/main/java/com/jupydroid/app/ui/spaces/SpacesViewModel.kt`, `SpacesHomeScreen.kt` |
| `di/AppContainer` | `app/src/main/java/com/jupydroid/app/di/AppContainer.kt` (`languageServerClients`), `app/src/main/java/com/jupydroid/app/WorkspaceDestinations.kt` |
| unit tests | `LanguageServerPortContract`, `StdioLanguageServerTest`, `LanguageServerClientsTest`, `SpacesViewModelTest`, `EditorViewModelTest`/`EditorTestFixtures` |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/data/space/StdioLanguageServerDeviceTest.kt` (real `/proc` read) |
| `.maestro/` flow + `scripts/` driver | `.maestro/language-server-lifetime-*.yaml`, `scripts/language-server-lifetime-driver.sh` |

## Tasks

One vertical slice: the port method, the counter, both triggers and the demo, because an adapter
with no entry point is not shipped.

- [ ] T1 — `LanguageServerPort.stop(space)`, the per-Space notebook count, `EditorViewModel.onCleared`,
      `SpacesViewModel.stop`/`delete`, the real-process device test, and the three-cycle tablet demo.

## Out of scope

- `GAP-035` — a stopped Space's open notebook must not respawn `pylsp` on a keystroke; that is the
  watch's gate on server existence, not this item.
- The file editor's language features (`JD-139`). When it lands it registers as another
  `LanguageServerClients` client, so the last-editor-close rule already covers it.
