# JD-144 — A Space's server answers in a third of the time it takes now

Milestone: `M13.5` · State: open · Depends on: — · Closes: GAP-240

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).
>
> Every figure below was read on the tablet `SM-X216B` and is quoted from where it was recorded; this
> document adds no measurement of its own. T1 re-reads the baseline in the session that builds the
> item, because a target is only meaningful against a "before" taken with the same flow on the same
> device.

## Outcome

Run on a Space's home becomes usable in about a third of the wait it costs today: the warm boot from
`starting jupyter_server` to an answered `GET api/status` falls from the recorded **8.846 s** median to
**≤ 2.95 s**, with Chat and the MCP `insert_cell` tool still working end to end.

### Completeness & UX states

No screen changes: this item moves work off the path a Run already walks. The rows are the states a
Run can be in before and after, so a regression has somewhere to land.

| Dimension | Expected behavior |
|---|---|
| Loading | Unchanged: the Space's home shows its running state from Run until the server answers, for a third as long |
| Empty (with actionable CTA) | Unchanged: a Space with no notebooks lists none once the server is up |
| Error (cause + recovery / retry) | Unchanged: a server that never answers still fails the start at `START_TIMEOUT` with the log tail; a Chat ask that arrives before the MCP port binds is the one new error window, settled by T6 |
| Success | A cell runs and prints its answer; Chat answers and `insert_cell` lands a cell in the open notebook |
| Persisted after kill & relaunch | Nothing this item writes is state; a relaunch's first Run must also be ≤ 2.95 s |
| Layouts & accessibility | `—`: no layout changes |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Tablet only (`SM-X216B`): a Space's server exists only on arm64, and on x86_64 `MainActivity` falls
back to `FakeKernelGateway`, which echoes a cell's source back as its output
([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. Install the debug build; launch; open `base`; tap **Run**; wait for the notebook list.
2. Tap **Stop**, then **Run**, five times in one app process (`.maestro/space-stop-run-twice.yaml` is
   the shape: three starts, no `Address already in use`).
3. `adb logcat -s JupydroidSpace` carries five `starting jupyter_server for Space base` →
   `jupyter_server listening on …` pairs; `python3 scripts/cold_path_report.py <captures>` prints each
   pair's Δ and the median. **The median is ≤ 2.95 s and every run is listed.**
4. In the Space's `run/`-archived server log, no `Update available:` line, and the first `api/status` is
   answered while `jupyter_server_mcp`'s start is still in flight.
5. Open Chat, ask for a cell insertion, and see the tool land in an open notebook
   (`.maestro/ai-chat-demo-ask.yaml`, `.maestro/agent-insert-cell-lands-part1-open.yaml` +
   `-part2-ask.yaml`). Ask once as soon as Chat opens — that is the window T6 measures.
6. Kill and relaunch, then **Run** once: still ≤ 2.95 s.
7. Install the release APK and run `scripts/shipped-release-sweep-driver.sh <label>` green.

Screenshots, UI dumps, `maestro.log` and `logcat` go under `evidence/<flow-name>/` (local, never
committed, [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | — | Its server is external to the app: no lifecycle to gate, a failed request becomes a `NetworkError` ([ADR-0193](../adr/0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)) |
| `vscode` | FULL | `src/vs/workbench/services/extensions/common/abstractExtensionService.ts` (`activateByEvent`), `.../lazyCreateExtensionHostManager.ts` | Extensions activate on an activation event and an extension host is created lazily, so nothing loads at window open |
| `vscode-jupyter` | PARTIAL | `src/kernels/jupyter/connection/jupyterConnection.ts` (`validateRemoteUri`) | Validates a server by an answered request; its extensions are client-side, so no server-side load sits on that boot |
| `intellij-community` | ABSENT | — | No Python server extension model; platform components are in-process |
| `termux-app` | ABSENT | — | No server to boot |
| `winlator` | ABSENT | `app/app/src/main/java/com/winlator/XServerDisplayActivity.java` | Its preloader closes on an outcome (the first X window), not on lazily loaded plugins |
| the shipped rootfs | PARTIAL | `usr/lib/python3.12/site-packages/jupyter_server/extension/manager.py` (`start_all_extensions`), `jupyter_server/serverapp.py` (`_post_start`), `jupyter_server_mcp/extension.py`, `fastmcp/settings.py` | Every extension's start hook is awaited before the loop reads a request; nbdime is the precedent for taking an extension's import off the boot, and the ACP chain is deferred by patch |

**Count:** 1 of 7 implements it (`vscode`, and for another runtime: event-gated activation of
in-process extensions). No reference answers this question for a Python server extension, so the
mechanism is settled by measurement and recorded in an ADR rather than ported.

## Implementation inventory

### `vscode@3f3380c668d07649b953eb8278354b2f263ea6ff`

| Concern | Files |
|---|---|
| Activation model | `src/vs/workbench/services/extensions/common/extensionDescriptionRegistry.ts`, `.../extensionsRegistry.ts` (`activationEvents`) |
| Lazy host | `src/vs/workbench/services/extensions/common/lazyCreateExtensionHostManager.ts` |
| Activation gate | `src/vs/workbench/services/extensions/common/abstractExtensionService.ts` (`activateByEvent`) |
| Failure handling | `src/vs/workbench/api/common/extHostExtensionService.ts` |

### `PrefectHQ/fastmcp@v4.1.2` (the version the image ships, 4.1.2)

| Concern | Files |
|---|---|
| The PyPI check on the boot | `fastmcp_slim/fastmcp/settings.py` (`check_for_updates`, default `"stable"`, `FASTMCP_CHECK_FOR_UPDATES`) |
| The banner that performs it | `.../settings.py` (`show_server_banner`, `FASTMCP_SHOW_SERVER_BANNER`); `jupyter_server_mcp/mcp_server.py` calls `log_server_banner` before uvicorn serves |
| Instrumentation on import | `.../settings.py` (`telemetry_mode`, default `"native"`, `FASTMCP_TELEMETRY_MODE`) |

### the shipped rootfs and `jupyter-ai-contrib/jupyter-server-mcp@d1823a5cdd1b`

| Concern | Files |
|---|---|
| The awaited hook | `jupyter_server/extension/manager.py` (`start_all_extensions`, `start_extension`), `jupyter_server/serverapp.py` (`_post_start`, `start_ioloop`) |
| The import on the hook | `jupyter_server_mcp/extension.py` (module-scope `from .mcp_server import MCPServer`), `jupyter_server_mcp/mcp_server.py` (`uvicorn`, `fastmcp`) |
| Our current deferral | `tools/rootfs/mcp_lazy_import_patch.py`, proved by `tools/rootfs/mcp_lazy_import_probe.py` |
| The MCP surface shipped | `tools/rootfs/jupyter_server_config.json` (one tool: `jupyter_ai_tools.toolkits.notebook:insert_cell`), `tools/rootfs/jupydroid_mcp_bearer.py` |
| Who consumes it | `reference/research_repos/jupyter-ai-acp-client/jupyter_ai_acp_client/default_acp_client.py` (`_get_mcp_servers`, `new_session(mcp_servers=…)`) |
| Where the URL is configured | `jupyter_ai_persona_manager/persona_manager.py` (`builtin_mcp_servers`), set whole in `JupyterServerLauncher.mcpServerArgs` |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Release verbosity | DEBUG (today) vs INFO, with a debug build keeping DEBUG | DEBUG is the account of every kernel investigation we could not otherwise see | INFO when the APK is not debuggable, read from the platform's `FLAG_DEBUGGABLE` in the composition root; the debug build keeps DEBUG |
| FastMCP's own cost | Defaults (`check_for_updates="stable"` → a PyPI round trip on the boot) vs the documented off | No update notice; nothing on a phone consumes it | `FASTMCP_CHECK_FOR_UPDATES=off` in the Space's server environment. `FASTMCP_TELEMETRY_MODE=off` only if T3's `-X importtime` says it pays — minimal change first |
| The awaited start hook | (a) upstream's module-scope import; (b) move the import (today); (c) move it and run its blocking work on a thread; (d) a second process | (a) blocks before the socket even binds; (c) lets the loop answer `api/status` during the load; (d) costs RAM and a second boot ([ADR-0080](../adr/0080-a-space-pre-starts-its-default-kernel-when-its-server-starts.md) is the shape of that price) | (c): today's deferral plus `asyncio.to_thread` for the import and construction. The ADR records that jupyter_server has no deferral setting, so a substitute is required and this is the smallest one |
| Remaining extension imports | Leave them vs extend ADR-0081's pre-read to every enabled extension package | A pre-read spends CPU it throws away, holding nothing ([ADR-0081](../adr/0081-the-app-pre-reads-each-spaces-server-import-when-its-process-starts.md)) | Extend the pre-read — the target sits about 0.6 s above the pre-read bare-server floor, so the extension imports have to be warm |

**The budget, from GAP-240's recording.** 8.846 s − 4.792 (MCP's start hook) − 0.929 (persona
manager's import) = 3.125 s before DEBUG is touched, and ADR-0081 measured the pre-read boot of
`jupyter_server.serverapp` alone at 2.37–2.38 s. That is why removing the MCP import alone cannot
reach the target, and why the pre-read (T5) is planned rather than hoped for.

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference | Gap |
|---|---|---|---|
| Readiness is an answered request | `ServingProbe`, `JupyterServerLauncher.awaitConnection` ([ADR-0193](../adr/0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)) | `vscode-jupyter@f01d80ca src/kernels/jupyter/connection/jupyterConnection.ts` | complete |
| Boot cost as a command | `scripts/cold_path_report.py` over `JupydroidSpace` logcat | — | complete |
| Release verbosity | `JupyterServerLauncher.kt` (`--ServerApp.log_level=DEBUG`, with its own "drop it to INFO when the app is feature-complete" note) | — | present and wrong for a release |
| FastMCP settings | unset | `PrefectHQ/fastmcp@v4.1.2 fastmcp_slim/fastmcp/settings.py` | absent |
| The MCP import off the loop | `mcp_lazy_import_patch.py` (moved, then awaited on the loop) | — | partial |
| Extension imports warm | `ServerImportPreReader` warms `import jupyter_server.serverapp` only | [ADR-0081](../adr/0081-the-app-pre-reads-each-spaces-server-import-when-its-process-starts.md) | partial |

## Deviations

A phone has no user to hold a debugger account for, so the release loses the server's DEBUG log and
the debug build keeps it; the kernel investigations that note was written for stay possible on the
build that has them.

## Open decisions

1. **An ask issued the moment Chat opens — settled by T6.** ACP passes the MCP servers when it
   creates a session (`jupyter_ai_acp_client/default_acp_client.py`, `_get_mcp_servers` →
   `new_session`), and the MCP port binds after the server answers. opencode connects each server
   inside `session/new` and keeps no client for one that refused, so the window would cost that
   session `insert_cell`. The app's own paths were measured creating their session after the bind
   (56 s and 5.4 s after it), so the window is not reachable through the app today, but the margin
   is the agent's own startup against a load that moves: the ACP client now waits for a loopback
   HTTP server, bounded, before it hands it over ([ADR-0225](../adr/0225-an-agent-is-handed-a-loopback-mcp-server-only-once-its-port-answers.md)).
   No UI waits for the MCP port.
2. **Whether T5 is needed.** T2–T4's measured sum decides it. If the sum already meets 2.95 s, T5
   closes on that reading with no code and says so in its commit body.

## Surface

| Layer | Files |
|---|---|
| `data/space` | `JupyterServerLauncher.kt` (`jupyterServerArgs`, `jupyterServerProcess`), `SpaceRuntime.kt` (`environment()`), `ServerImportPreReader.kt`, `AndroidServerImportPreReader.kt` |
| `di/AppContainer` | the debuggable flag, from `applicationInfo.flags` |
| rootfs | `tools/rootfs/mcp_lazy_import_patch.py`, `mcp_lazy_import_probe.py`, `mcp_bearer_probe.py`, `Dockerfile` |
| unit tests | `JupyterServerLifecycleArgsTest.kt`, `JupyterServerLauncherSpaceTest.kt`, `ServerImportPreReaderTest.kt` |
| `.maestro/` flows + `scripts/` | `space-stop-run-twice.yaml` (five starts), `ai-chat-demo-ask.yaml`, `agent-insert-cell-lands-*`, `scripts/cold_path_report.py`, `scripts/shipped-release-sweep-driver.sh` |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each, and the measurement a task
owes is named with it.

- [x] T1 — **The baseline, re-read on the tablet.** Five warm starts of `base` at **6,580 / 7,220 /
      6,627 / 6,911 / 7,074 ms, median 6.911 s**, from the app's own `starting jupyter_server for Space
      base` → `jupyter_server listening on` pair (`scripts/warm-start-driver.sh`, one Stop and one Run
      per flow run, `.maestro/space-stop-run-once.yaml`). Read on the pinned proot
      (`libproot.so` sha256 `ed61dec4…`), so this is the baseline a third is measured against, not the
      8.846 s recorded before it: a third of it is 2.30 s, and whether the target stays ≤ 2.95 s (43 %
      of this baseline) or follows the arithmetic is this item's own decision to record in its ADR.
      The Space's archived server log from the same session: `jupyter_ai_persona_manager` imports in
      **0.6112 s**, `jupyter_server_mcp`'s start prints `Starting MCP server … on port 39891` 3.6 s
      after the import block and still carries `Update available: 4.2.8`, and the first `200 GET
      /api/status` is answered **0.44 s** after that. No code: the command is the deliverable.
- [x] T2 — **A release server logs at INFO.** The level comes from the platform's `FLAG_DEBUGGABLE`,
      read in `di/AppContainer` and passed into `jupyterServerArgs`; `JupyterServerLifecycleArgsTest`
      asserts both paths. Measure the pair before and after.
- [x] T3 — **FastMCP stops checking PyPI on the boot.** `FASTMCP_CHECK_FOR_UPDATES=off` on the
      server process alone (`mcpServerEnvironment`), asserted by `JupyterServerFastMcpUpdateCheckTest` -
      the value, and that a Space's own variable cannot turn it back on;
      `tools/rootfs/fastmcp_offline_probe.py` proves in the image that the setting reads `off` and
      that neither the import nor the check connects (the same probe with the variable unset fails on
      `connected to ('151.101.192.223', 443)`); `-X importtime` over `import fastmcp` reads 0.729 s
      and 0.767 s, importing no `opentelemetry` module either way, so `FASTMCP_TELEMETRY_MODE=off` is
      not adopted. Measured: five warm starts **6,680 / 6,867 / 7,103 / 6,822 / 6,807 ms (median
      6.822 s)** before and **7,259 / 7,035 / 7,356 / 7,374 / 6,978 ms (median 7.259 s)** after, and
      three interleaved batches of three put both sides in the same 6.5-7.4 s band with the server's
      own start → first `api/status` at 6.12 s against 6.14 s - this Wi-Fi answers the fetch in about
      30 ms, so the pair bounds the change and the request's removal is what was proved: the after
      side writes no version cache and its run log carries no `Update available:` line.
- [x] T4 — **The MCP extension's load leaves the served path.** Keep the deferral into the start hook
      and run the hook's whole preparation - the import, `MCPServer`'s construction, its middleware and
      its tools - on `asyncio.to_thread`, so the loop answers `api/status` while it loads;
      `stop_extension` keeps upstream's shape. `mcp_lazy_import_probe.py` still proves the import is
      off the module scope; `server_serves_during_mcp_load_probe.py` proves a request is answered
      between the hook's start and its tool registration - the property the first probe ("answered
      while the port is unbound") was measured to pass without the change; `mcp_bearer_probe.py`
      proves the port still serves with the token and still refuses without. Measured five warm starts
      a side: median **7.014 s** before and **3.408 s** after (3.404 / 3.508 / 3.408 / 3.427 /
      3.305).
- [x] T5 — **The pre-reader warms every enabled extension package**, not only
      `import jupyter_server.serverapp` ([ADR-0081](../adr/0081-the-app-pre-reads-each-spaces-server-import-when-its-process-starts.md)'s
      own mechanism, one command, `ServerImportPreReaderTest`). Ran only if T2–T4 leave the median
      above 2.95 s, and its first step is the reading that decides it. **Measured and declined**
      ([ADR-0224](../adr/0224-warming-the-extensions-a-start-imports-is-measured-and-declined.md)):
      the command was built - asking `ExtensionConfigManager` which packages the image enables, so no
      list lives in the app - and a device test proved it loads all nine (every one absent before the
      change, present after). Five warm starts a side on `SM-X216B`: the Stop-then-Run pair **3420 →
      3425 ms** (unchanged), the first Run after the relaunch **4073 → 3769 ms** (−0.30 s), and the
      pre-read itself **5223 → 7423 ms** (+2.2 s of launch work). It does not touch the reading this
      item is judged by, so the code is reverted and the measurement recorded; the remaining
      distance to the target is execution, not reads. No code shipped.
- [x] T6 — **Chat and `insert_cell` after the change**, including an ask issued as soon as Chat
      opens; settles Open decision 1. Measured on `SM-X216B`: the MCP port binds **6.61 / 8.92 /
      9.75 s** after the first answered `api/status` (the server's own log in three runs), and
      opencode 1.19.3 connects every MCP server inside `session/new` and keeps no client for one
      that refused (`sst/opencode@v1.19.3` `packages/opencode/src/acp/service.ts`
      `registerMcpServers`, `.../mcp/index.ts` `create`/`tools`), so a session created in that
      window silently loses the tool. The app's own paths were measured against it: a new chat's
      session was created **56 s** after the bind (the agent pick came late), and a chat whose agent
      was already chosen, reopened by a Stop-then-Run, **5.4 s** after it - so the window is not
      reachable through the app as measured, but the 5 s margin is opencode's initialize time
      against an MCP load that moves with CPU contention, not a guarantee. The client now carries
      it: `jupydroid_mcp_ready.await_mcp_servers` waits (loopback HTTP only, 20 s bound, then
      proceeds with a log line) before `session/new` and `session/load` in
      `default_acp_client.py`; `acp_mcp_ready_probe.py` gates it (red: `create_session returned in
      0.000 s, before the port bound at 0.4 s`). `.maestro/chat-first-ask-part1-*` +
      `-part2-ask` + `-part3-answer` through `scripts/chat-first-ask-driver.sh` asks with no wait
      for the port and reads the tool call, the saved notebook and the session's position against
      the bind. ADR-0225 records the decision; the rootfs moves to 29.
- [ ] T7 — **The item's verification**: five warm starts at the target, the Chat flows, and the
      release sweep green on the tablet.

## Out of scope

The persona manager's own 0.929 s import (`jupyter_ai_persona_manager/__init__.py` pulls
`jupyterlab_chat`) is measured and reported; if the target needs it, repairing it is its own item,
because there is no documented setting and the repair would be a second deferral. The kernel's and the
language server's start costs stay with their own items.
