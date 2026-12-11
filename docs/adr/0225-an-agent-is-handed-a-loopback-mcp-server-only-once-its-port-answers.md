# ADR-0225 — An agent is handed a loopback MCP server only once its port answers

Status: accepted
Date: 2026-12-11

## Context

A Space's **Run** returns on the first answered `GET api/status` ([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)),
and since the MCP extension's preparation runs on a worker thread the server answers while that
preparation is still loading ([ADR-0223](0223-a-server-extensions-load-leaves-the-loop-that-answers.md)).
The MCP port therefore binds **after** the app's Run returns. The tablet's `SM-X216B` server logs
measure it three times: `Starting MCP server … with transport` and `✅ MCP server started on port`
follow the first `200 GET /api/status` by **9.75 s** (2026-12-11T05:27), **6.61 s** (05:57) and
**8.92 s** (06:03).

`jupyter_ai_acp_client` 0.3.3 builds the agent's MCP server list in the server process and passes it
to `session/new` and `session/load` unchanged (`jupyter_ai_acp_client/default_acp_client.py`,
`create_session` and `_load_session_rpc`). opencode 1.19.3, the harness the Chat ships, connects each
server inside `session/new` and keeps no client for one that refused: `newSession` calls
`registerMcpServers`, which calls `sdk.mcp.add` for every server
(`sst/opencode@v1.19.3` `packages/opencode/src/acp/service.ts`), and `create` connects a
`StreamableHTTPClientTransport` with a 30 s budget while `tools()` lists only clients whose status is
`connected` (`.../packages/opencode/src/mcp/index.ts`). A refusal is logged and kept: that session
never offers `insert_cell`, and the agent answers as if the notebook tool did not exist.

**What the app's own paths measured.** A new chat needs an agent picked, and with two harnesses
installed the chip asks; the session was created **56 s** after the bind (2026-12-11T05:58, one
harness picked at 05:57:52, `session/new` at 05:58:03). A chat whose agent was already chosen and
which was reopened by a Stop-then-Run created its session **5.4 s** after the bind (06:04:00.625
against 06:03:55.196): the chat's socket connected 5 s after the answer, the personas took 3 s and
opencode's own `initialize` 5.8 s. So in the app as measured, the window is **not** reachable: the
chat path is longer than the MCP load, by 5 s at the narrowest.

That margin is not a contract. It is opencode's initialize time on one tablet against an MCP load
whose length depends on CPU contention with the kernel pre-start and the pre-read. A slower MCP boot
or a faster agent inverts it, and `session/new` is then handed a URL nothing listens on. The
question is which side carries the guarantee.

## Decision drivers

- Readiness is an answer, never a file ([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)).
- No repair at the caller that hides the race: a longer chat timeout, a retry of the whole chat, or
  a UI that waits for the MCP port all spend the wait on every chat, including the ones that need no
  tool.
- The wait must be bounded and must not fail a chat when a server is genuinely broken.
- One place, covering every harness's new and reloaded sessions.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave it: the app's paths measured after the bind | Nothing to edit | The guarantee is a 5 s margin between two independent startups; when it inverts the tool is silently lost |
| Gate Run until the MCP port answers | The agent can never see a dead URL | Undoes this item's whole gain: Run returns at 3.4 s and the MCP at 6.7-9.8 s |
| Gate the Chat panel until an app-side probe answers | No server patch | Holds every chat, tool or not, for the MCP's load; needs the app to read `jpserver-mcp-<pid>.json`, which ADR-0193 forbids as readiness, and cannot cover a reloaded session any better |
| Wait at the ACP client that consumes the list (**chosen**) | One place, both `session/new` and `session/load`, every harness; free when the port is up; bounded | A second patch to `jupyter_ai_acp_client`, which the image already patches twice |
| Retry the registration inside the agent | The client stays untouched | opencode is a sealed binary; no patch point |

## Decision

`tools/rootfs/jupydroid_mcp_ready.py` waits for each **loopback HTTP** MCP server in the list before
it is handed over: a TCP connection to the URL's host and port, retried every 100 ms for at most
**20 s**, which is above the 9.75 s measured with room for a slower boot. A remote server is not
this device's to wait for and is passed over untouched. A loopback server that never accepts ends the
wait at the bound, logs which server it was, and is handed over anyway, so a broken tool costs one
wait and never the chat.

`tools/rootfs/acp_mcp_ready_patch.py` inserts the call at the two places that consume the list:
`JaiAcpClient.create_session`, between `_get_mcp_servers` and `conn.new_session`, and
`_load_session_rpc`, between `_get_mcp_servers` and `conn.load_session`. Each anchor must match
exactly once, so an upstream release that changes either method fails the image build.

A TCP accept is true readiness here rather than a proxy for it: `jupyter_server_mcp` starts uvicorn
only after its import, `MCPServer`'s construction, the middleware and the tool registration have all
finished (`usr/lib/python3.12/site-packages/jupyter_server_mcp/extension.py`, `_prepare_mcp_server`
then `start_server` and `_confirm_mcp_server_started`), so the port cannot accept before the tools
the agent asks for exist.

`tools/rootfs/acp_mcp_ready_probe.py` gates it at image build time: a port closed now and bound
0.4 s later is waited for by the module and by a real `JaiAcpClient.create_session` (a fake
connection, so no agent is spawned); a non-loopback URL is passed over at once; a port that never
binds ends the wait at its timeout; and `_load_session_rpc` carries the same call before
`conn.load_session`. Before the patch, `create_session returned in 0.000 s, before the port bound at
0.4 s`.

## Consequences

- The first session of a server opened inside the MCP's load waits up to the MCP's bind and then
  proceeds; no screen changes and no state is written. When the port is already up, the wait is one
  accepted TCP connection.
- The window cannot be exercised through the app's own flows on this tablet, because they create
  their session after the bind (the measurements above). The wait is therefore a guarantee against
  the ordering inverting, not a repair of a flow that fails today; the first-ask flow records where
  the ask and the session sat against the bind so an inversion would be seen.
- A person's own loopback MCP server that is down delays the first session by at most 20 s before
  the chat proceeds without its tools. That server already failed every session before this; it now
  says so in the server log.
- The bundled rootfs version moves to 29, so an installed Space re-extracts its image: `/usr/local`
  is emptied, and the Chat harnesses are installed again from Space Settings while the Space's home
  (their sign-ins included), `/pkgs` and workspace survive.

**This forbids** treating a chat's first message as the trigger for a session's MCP list (the
persona's preparation decides it), gating Run or the whole Chat panel on the MCP port, and
unboundedly waiting for a server that is not on loopback.
