# ADR-0242 — The MCP server loads on first demand, not at every server start

Status: accepted
Date: 2026-12-27

## Context

[ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md) moved `jupyter_server_mcp`'s
preparation off the loop that answers `api/status` so a Space's Run no longer waits for it. The wait
left, but the work stayed: every Space start imports FastMCP, uvicorn and starlette, constructs the
MCP server, registers its tools and starts its own HTTP port and uvicorn loop.

Measured on `SM-X216B` in the perf-guest-startup research, with the extension set otherwise the
same:

- all enabled: idle PSS **101 976 kB**, idle CPU **100 ms / 10 s** (~1.0 % of a core), server boot
  2 163.8 ms and settle CPU **2 510 ms** from the first answer until the MCP worker finished;
- no MCP: idle PSS **54 128 kB**, idle CPU **0 ms / 10 s**, boot 2 121.7 ms and settle CPU **220 ms**;
- the server at the first answered `api/status` is **48.3 MB** before the MCP worker grows it to
  ~102 MB; uvicorn's 10 Hz `main_loop` (`uvicorn/server.py:242-249`) is the server's idle CPU.

That is **47.8 MB of the server's idle footprint (47 %), all of its idle CPU and ~2.3 s CPU per
start** paid whether or not Chat is ever opened. The boot latency ADR-0223 repaired is not the cost
this decision addresses; the steady-state cost is.

Consumers of the MCP server are: the app's Chat (the ACP persona's `session/new` receives the
built-in server URL and token through `PersonaManager.builtin_mcp_servers`, and
`jupydroid_mcp_ready.await_mcp_servers` waits for its port before the session is proposed), the
persona manager's persona preparation, and any caller of the authenticated MCP port. A direct
`POST /api/mcp/start` on the main Jupyter server lets the app warm the load as soon as a chat opens.

ADR-0223's own "This forbids ... any second deferral or shim for the same load" was written against
a boot-latency claim; this decision replaces that claim with measured idle RAM/CPU, keeps the
extension's start hook and the authenticated port/token guarantees, and updates the probes.

## Decision drivers

- A Space that never opens Chat must not carry the MCP stack.
- Chat, the AI tools in a Space and any other MCP consumer must work the first time they are needed;
  the first use may pay a bounded, measured load delay.
- The token guard, runtime file, `insert_cell` tool list, and `api/status` responsiveness during the
  load all stay as they are.
- Third-party packages are not edited upstream: the extension's own hooks and a patch at image build
  time carry the behavior, gated by build-time probes.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep ADR-0223's load on every start | No consumer changes | 47.8 MB PSS, ~1 % core and 2.3 s CPU paid on every Space start |
| Disable the MCP extension in config and start a separate server | Simple switch | Loses the configured bucket/tools/middleware and the extension's own runtime/token integration; must duplicate its handlers |
| Keep the extension loaded but start its stack on first demand (**chosen**) | Extension traits/config/handlers stay; consumers trigger through one gate; no loss of features | A build-time patch of `extension.py` and a new authenticated trigger route; first use pays the load |

## Decision

`tools/rootfs/mcp_on_demand_patch.py` edits jupyter-server-mcp 0.4.1's `extension.py` at image build
time, with exact-match anchors:

- `start_extension` (the server-start hook) only logs `MCP server starts on demand`; the module scope
  imports no `MCPServer` and carries no heavy modules (`tools/rootfs/mcp_lazy_import_probe.py`).
- `initialize_settings` installs `tools/rootfs/jupydroid_mcp_on_demand.OnDemandStart` and publishes
  the trigger and configured port in the web app settings; the same settings are visible to the
  extension's new `POST /api/mcp/start` handler and to the in-process ACP wait.
- `OnDemandStart` runs one preparation at a time, shared by concurrent callers, retried after a
  failure, and runs the preparation on a worker thread through `asyncio.to_thread` so `api/status`
  still answers while it loads. The authenticated handler answers `202` immediately; a tokenless
  caller gets `401/403`.
- `jupydroid_mcp_ready.await_mcp_servers` requests the start when the loopback endpoint it is about
  to wait for is this server's own MCP port, then keeps its bounded TCP wait. This is the trigger in
  the ACP client's `create_session` and `_load_session_rpc` (both `session/new` and `session/load`).
- The app's Chat (`extensions/ai/.../OkHttpAgentChat.kt`) posts `api/mcp/start` with the server token
  as soon as a chat opens, so a person typing the first question overlaps the load; the ACP wait is
  still the guarantee.
- `tools/rootfs/server_serves_during_mcp_load_probe.py` gates: no MCP listener and no load log after
  `api/status` answers; a tokenless `POST /api/mcp/start` is refused and starts nothing; the token's
  first request answers `202` and starts one load; `200 GET /api/status` sits between
  `Starting MCP server ... on port ...` and `Registering tool: ...`; the port binds.
  `tools/rootfs/mcp_bearer_probe.py` triggers the start before proving the port still refuses a
  tokenless caller and serves `insert_cell` with the token.

The bundled rootfs version moves to 32 so an installed Space re-extracts the image; `usr/local`
survives a bump (ADR-0231).

## Consequences

- A Space start no longer loads FastMCP/uvicorn/starlette or binds the MCP port. The idle server is
  the no-MCP measurement above until a chat opens; the first Chat use pays the MCP preparation
  (measured on the tablet in the change report) and the ACP wait hands the agent the port only after
  it accepts.
- `jpserver-mcp-<pid>.json` appears only after the first trigger, not at server start; drivers that
  probe the port directly call `POST /api/mcp/start` (or `start_mcp` in `scripts/space-server.sh`).
- The app's trigger is best effort: a refused/failed `api/mcp/start` is logged (`chat.mcp.start.failed`)
  and the ACP session's own trigger/wait still covers the chat.
- MCP stopped/restarted behavior is unchanged; a server restart starts unloaded and loads again on
  the next consumer request. A failed load logs and leaves the server serving without tools, and a
  later request retries.
- The start hook remains the extension point, now a no-op log; the build probes gate both the
  unloaded start and the off-loop load.

**This forbids** starting the MCP stack at server start again, adding a second heavy import to an
extension start hook, or dropping the token/loopback guard on the on-demand trigger; a future
release that adds an upstream on-demand hook should replace this patch and probe rather than stack
another deferral on it. The peer poll-loop defect observed in the research (router/persona 100 ms
waits when the other extension is disabled) is not reached by this change, which keeps both
extensions enabled; it remains a separate item.
