# JD-162 — A Space's server stops importing the persona manager before its socket answers

Milestone: `M13.5` · State: open · Depends on: JD-144 · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).
>
> Every figure below is quoted from where it was recorded and adds no measurement of its own. T2
> re-reads the baseline in the session that builds the item, because the pair is only meaningful
> against a "before" taken with the same flow on the same device.

## Outcome

A Space's **Run** stops waiting for the AI persona manager's import: the socket answers, and the
extension - its imports, its handlers and its `PersonaManager` trait - loads behind it on a worker
thread, while Chat still finds its agent and the MCP `insert_cell` tool still lands.

### Completeness & UX states

No screen changes: this item moves work off the path a Run already walks. The rows are the states a
Run and Chat can be in before and after, so a regression has somewhere to land.

| Dimension | Expected behavior |
|---|---|
| Loading | Unchanged: the Space's home shows its running state from Run until the server answers, for the persona manager's import less |
| Empty (with actionable CTA) | Unchanged: a Space with no notebooks lists none once the server is up |
| Error (cause + recovery / retry) | The deferred load's failure is logged by `ExtensionManager.start_extension` and the server serves with no personas, as a failed `MCPServer(...)` already leaves the MCP port without tools; a start that never answers fails at `START_TIMEOUT` with the log tail, unchanged |
| Success | A cell runs and prints its answer; Chat lists the personas, answers, and `insert_cell` lands a cell in the open notebook |
| Persisted after kill & relaunch | Nothing this item writes is state; a relaunch's first Run is behind the socket too |
| Layouts & accessibility | `—`: no layout changes |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Tablet only (`SM-X216B`): a Space's server exists only on arm64, and on x86_64 `MainActivity` falls
back to `FakeKernelGateway`, which echoes a cell's source back as its output
([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. Install the debug build; launch; open `base`; tap **Run**. The first start re-extracts the image
   (the version bumps), so this start is not one of the five measured.
2. Tap **Stop**, then **Run**, five times in one app process:
   `scripts/warm-start-driver.sh --starts 5`. Each capture holds one
   `starting jupyter_server for Space base` → `jupyter_server listening on …` pair, and
   `scripts/cold_path_report.py` prints every pair and the median.
3. Pull the last start's server log from the Space's `run/` and run
   `python3 scripts/read_boot_order.py <log>`: the first `200 GET /api/status` is on an earlier line
   than `Registered jupyter_ai_persona_manager server extension`, and the report names
   `Extension package jupyter_ai_persona_manager took …s to import` with a time under 0.1 s.
4. Open Chat and ask: the agent answers (`.maestro/ai-chat-demo-ask.yaml`,
   `scripts/ai-chat-demo-driver.sh`).
5. Ask the agent to insert a cell: `insert_cell` lands `print(42)` in the open notebook
   (`.maestro/agent-insert-cell-lands-part*.yaml`, `scripts/agent-insert-cell-lands-driver.sh`).
6. Kill and relaunch, then **Run** once: step 3's order holds again and Chat still answers.

Screenshots, UI dumps, `maestro.log` and `logcat` go under the local `evidence/` tree (never
committed, [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

**Every reference gets a row.** The question is "does a server answer before an in-process
extension's load completes, and which mechanism defers it".

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | Its server is external to a browser page, and it is itself a server extension: no lifecycle to gate |
| `vscode` | FULL | `src/vs/workbench/services/extensions/common/lazyCreateExtensionHostManager.ts`, `.../abstractExtensionService.ts` (`activateByEvent`) | Extensions activate on an event, and the host is created lazily, so nothing loads at window open |
| `vscode-jupyter` | PARTIAL | `src/kernels/jupyter/connection/jupyterConnection.ts` (`validateRemoteUri`) | Validates a server by an answered request; its extensions are client-side |
| `intellij-community` | ABSENT | — | No server extension model; platform components are in-process |
| `termux-app` | ABSENT | — | No server to boot |
| `winlator` | ABSENT | `app/app/src/main/java/com/winlator/XServerDisplayActivity.java` | Its preloader closes on an outcome (the first X window), not on lazily loaded plugins |
| the shipped rootfs | PARTIAL | `usr/lib/python3.12/site-packages/jupyter_server/serverapp.py` (`initialize`, `init_server_extensions`, `load_server_extensions`), `.../jupyter_server/extension/manager.py`, `.../jupyter_server/extension/application.py` (`_start_jupyter_server_extension`) | Every extension package is imported and initialized before the bind; the documented post-start hook runs after it |

**Count:** 1 of 7 implements it (`vscode`, in another runtime). No reference answers this for a Python
server extension, so the mechanism is settled by the runtime's own hook and by measurement, and
recorded in an ADR rather than ported.

## Implementation inventory

### `jupyter-ai-contrib/jupyter-ai-persona-manager@d5ed04bc6dfa` (the 0.2.2 the image ships)

| Concern | Files |
|---|---|
| The pre-bind import | `jupyter_ai_persona_manager/__init__.py` (ten module-scope imports), `jupyter_ai_persona_manager/extension.py` (§module scope: `handlers`, `PersonaManager`, `register_persona_event_schemas`) |
| What it costs | `jupyter_ai_persona_manager/base_persona.py`, `awareness_models.py`, `persona_manager.py` (pydantic, `jupyterlab_chat`, `importlib_metadata`) |
| Handlers | `jupyter_ai_persona_manager/handlers.py` (`AvatarHandler`, `MessageHandler`, `CancelHandler`, `build_avatar_cache`) |
| The extension app | `jupyter_ai_persona_manager/extension.py` (`PersonaManagerExtension.initialize_settings`, `_default_persona_id`, `_init_persona_manager`, `_setup_router_integration`) |
| Its config touch on the server | `extension.py` `_link_jupyter_server_extension` (`ContentsManager.allow_hidden`, `hide_globs`) |
| Chat lifecycle | `extension.py` `_on_router_chat_init`, `_on_router_chat_stop`; `jupyter_ai_router/router.py` (`observe_chat_init`) |
| Live chats | `jupyterlab_chat/chat_manager.py` (`web_app.settings["chats_by_id"]`) |

### `jupyter-server/jupyter_server@v2.21.1` (the runtime the image ships)

| Concern | Files |
|---|---|
| Where the import happens | `jupyter_server/serverapp.py` (`initialize` → `init_server_extensions` → `load_server_extensions`), `jupyter_server/extension/manager.py` (`ExtensionPackage._load_metadata`, `ExtensionPoint._valid_metadata`), `jupyter_server/extension/utils.py` (`get_metadata`, which logs the import time) |
| Where the bind happens | `jupyter_server/serverapp.py` (`init_httpserver` schedules `_bind_http_server`; `start_ioloop` schedules `_post_start` after it) |
| The post-bind hook | `jupyter_server/extension/manager.py` (`start_all_extensions` → `_get_starter` → `app._start_jupyter_server_extension`), `jupyter_server/extension/application.py` |
| Why the link cannot move | `jupyter_server/serverapp.py` (`init_server_extensions` precedes `init_configurables`) |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Where to defer | (a) upstream's pre-bind import; (b) defer the whole extension loading in `jupyter_server` for every package; (c) defer this extension's own heavy content behind the socket | (b) removes every extension's import at once, but `link_all_extensions` runs before `init_configurables`, and this extension's link writes `ContentsManager.allow_hidden`/`hide_globs`; deferred, those settings arrive after the manager is built and are silently dropped | (c): the smallest substitution that keeps the link's config guarantee, and the one the runtime's documented `_start_jupyter_server_extension` hook exists for |
| What to defer | imports only vs imports + handlers + settings + trait | imports only leaves `initialize_settings`'s `PersonaManager` import pre-bind through `_default_persona_id` | imports, handlers, settings and the trait together: the measured 0.87 s is the import, and the rest is a few milliseconds once the modules are cached |
| Threading | run it on the loop vs `asyncio.to_thread` | on the loop, the answer waits for the import as it does today | `asyncio.to_thread`, the ADR-0223 shape: the loop answers while the worker imports |
| A chat that connects during the load | accept it vs replay `_on_router_chat_init` over the live chats | accepting leaves that chat persona-less for its lifetime, and the item's own criterion is that Chat finds its agent | replay over `web_app.settings["chats_by_id"]` once the observers are registered |
| The window's surface | gate Run on the load vs leave `/api/ai/*` unanswered briefly | gating Run defeats the item | `/api/ai/*` 404s for the load window, as the MCP port already binds after the answer ([ADR-0223](../adr/0223-a-server-extensions-load-leaves-the-loop-that-answers.md)) |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference | Gap |
|---|---|---|---|
| Readiness is an answered request | `data/space/ServingProbe.kt`, `JupyterServerLauncher.awaitConnection` ([ADR-0193](../adr/0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)) | `vscode-jupyter@f01d80ca src/kernels/jupyter/connection/jupyterConnection.ts` | complete |
| An extension's load off the answer path | `tools/rootfs/mcp_lazy_import_patch.py` + its probe, `tools/rootfs/acp_lazy_import_patch.py` | `jupyter_server`'s `_start_jupyter_server_extension` hook | partial: the persona manager, the largest remaining import, still loads pre-bind |
| The boot pair as a command | `scripts/warm-start-driver.sh`, `scripts/cold_path_report.py` | — | complete |
| Which side of the answer an import is on | the build-time MCP probe only; a boot's own log is read by eye | — | absent: `scripts/read_boot_order.py` |

## Deviations

The extension's own `initialize_settings` is empty until the deferred load runs, so
`page_config_data["jupyter_ai_default_persona"]` and the persona event schemas land a few hundred
milliseconds after the socket answers. The app draws its surfaces natively and fetches no page in
that window; a browser loading JupyterLab's page from this server would read the default persona as
absent. That is stated in the ADR and in a comment at the deferred call.

## Open decisions

1. **The target.** Fixed after T2's baseline: the warm pair's median falls by the persona manager's
   import time measured on the same device, reported to the millisecond beside every start and not
   rounded (the discipline of [ADR-0227](../adr/0227-a-boots-target-is-the-ratio-it-was-opened-against.md)).
   The structural claim - registration after the first answered `api/status` - is separate from it
   and is what `scripts/read_boot_order.py` decides.
2. **`jupyterlab_chat`'s remaining import.** Once the persona manager is behind the socket, the chat
   chain (`jupyter_ydoc`, `pycrdt`) is paid by `jupyterlab_chat`'s own package import, about 0.19 s
   from the recorded profile. This item does not move it; the ADR names it as the next cost.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | `—` |
| `domain/port` | `—` |
| `data/<mechanism>` | `app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt` (`BUNDLED_ROOTFS_VERSION`) |
| `data/fake` | `—` |
| `ui/<screen>` | `—` |
| `di/AppContainer` | `—` |
| unit tests | `scripts/read_boot_order_test.py` |
| instrumented tests | `—` |
| `.maestro/` flow + `scripts/` driver | existing `ai-chat-*`, `agent-insert-cell-lands-*` flows and drivers; `scripts/read_boot_order.py` |
| image | `tools/rootfs/persona_manager_deferred_load_patch.py`, `tools/rootfs/server_serves_during_persona_load_probe.py`, `tools/rootfs/Dockerfile` |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] T1 — `scripts/read_boot_order.py` and its tests: the first answered `api/status`, the persona
  manager's registration and its import line, with the verdict and the exit code. Host-only.
- [x] T2 — the baseline on the tablet: five warm pairs, the server log's per-package import lines,
  `read_boot_order.py` red on the pre-patch log, and the `-X importtime` breakdown re-read.
- [x] T3 — the probe, red against an image built from the parent Dockerfile, then the patch behind
  it and the Dockerfile wiring; probe green in the image build, and `BUNDLED_ROOTFS_VERSION` 30 → 31.
- [ ] T4 — the ADR: the substitution, its measurement, the declined one-place deferral and the
  config-ordering proof, the chat replay and the window's surface.
- [ ] T5 — after: five warm pairs, the order on a device log, Chat answering, `insert_cell` landing,
  kill and relaunch, with the captures in the local evidence tree.
- [ ] T6 — ship: GAP-240's note, the backlog row, the PRD deleted.

## Out of scope

- `jupyterlab_chat`'s own package import (the next cost in the same boot).
- A readiness gate for Chat while the load runs: the chat replay makes the window harmless, and a
  gate would put the load back on the path a Run waits on.
