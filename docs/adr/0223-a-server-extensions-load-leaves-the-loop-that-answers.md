# ADR-0223 — A server extension's load leaves the loop that answers

Status: superseded by [ADR-0242](0242-the-mcp-server-loads-on-first-demand-not-at-server-start.md)
Date: 2026-12-11

## Context

A Space's **Run** returns when the server answers a request, not when it writes a file: `ServingProbe`
(`app/src/main/java/com/jupydroid/app/data/space/ServingProbe.kt`) asks `GET api/status` with the
server's token, and `JupyterServerLauncher.awaitConnection` returns only on a 2xx
([ADR-0193](0193-a-start-is-complete-when-the-server-answers-not-when-its-runtime-file-exists.md)).
On `SM-X216B` that warm boot medians **7.014 s** over five starts (6.648 / 6.853 / 7.118 / 7.014 /
7.322 s), from the app's own `starting jupyter_server for Space base` → `jupyter_server listening on`
pair (`scripts/warm-start-driver.sh`).

`jupyter_server` binds its socket, writes its runtime file and starts its loop before any extension's
start hook runs, then awaits every hook on that same loop: `start_ioloop` schedules `_post_start`, and
`_post_start` awaits `ExtensionManager.start_all_extensions`
(`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`,
`usr/lib/python3.12/site-packages/jupyter_server/extension/manager.py`). The package offers no setting
that defers a hook or runs one elsewhere: jupyter-server-mcp, 0.4.1 at
https://github.com/jupyter-ai-contrib/jupyter-server-mcp@d1823a5cdd1b, whose `extension.py` imported
`MCPServer` at module scope paid that import before the socket was bound at all, and the deferral into
`start_extension` ([ADR-0118](0118-the-app-is-the-commands-toolkits-web-client-and-the-mcp-port-takes-the-servers-token.md))
moved the wait onto the loop that answers.

The hook is the expensive one. Importing `MCPServer` loads fastmcp, uvicorn and starlette - 3.90 s
when it ran at module scope (`Extension package jupyter_server_mcp took 3.9009s to import`, the
tablet's own log) - and the shipped server log carried the same import inside the hook: 3.473 s
between the last extension started and `Starting MCP server`, with the first `200 GET /api/status`
501 ms after it. Nothing a waiting request asks for needs fastmcp, the tools or the middleware.

## Decision drivers

- Readiness is the answer, so the answer's latency is the thing to shorten.
- No repair at the caller: raising `ServingProbe`'s timeout or polling harder would hide the block,
  not remove it.
- Native first: where the runtime has a mechanism, use it. `jupyter_server` has none for this, so the
  smallest substitute that keeps every upstream guarantee is required, and it must be documented and
  gated rather than sprinkled.
- The MCP port must still serve `insert_cell`, and only to a caller holding the server's token.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Upstream's module-scope import | Nothing edited | The socket binds only after the import; the whole wait is paid before the server exists |
| Defer the import into `start_extension` (shipped before this) | The import no longer delays the bind | The hook runs on the loop that answers, so the app's first `api/status` waits for it: 3.47 s of the 7.014 s |
| Defer it and run the whole preparation on a worker thread (**chosen**) | The loop answers while the worker loads; no caller changes | A substitution for a setting upstream does not have, so the image build has to gate it |
| A second process for the MCP server | The server loop never sees the load | A second boot and a second interpreter's RAM for a port the app already waits on ([ADR-0080](0080-a-space-pre-starts-its-default-kernel-when-its-server-starts.md) is the shape of that price) |

## Decision

`tools/rootfs/mcp_lazy_import_patch.py` keeps the import off the module scope and runs the extension's
whole preparation - the import, `MCPServer`'s construction, its middleware and its tools - on a worker
thread, from `start_extension`, through `asyncio.to_thread`. The hook's `Starting MCP server` line is
written before the thread hop, so the server log states the order. `stop_extension` and everything
after the preparation keep upstream's shape.

`tools/rootfs/server_serves_during_mcp_load_probe.py` gates it at image build time, after the strip:
it starts the image's own `jupyter_server` with the image's config and reads three lines of the
server's log - the hook's start, the tool registration that ends its preparation, and a
`200 GET /api/status` - and fails unless an answer sits between the first two. That is the property
the app's boot depends on, and it is the one an on-loop preparation cannot satisfy, because the hook
yields nowhere between them. `mcp_lazy_import_probe.py` still proves the import left the module scope,
and `mcp_bearer_probe.py` still proves the port serves `insert_cell` with the token and refuses
without it.

The first version of the probe measured a weaker property - `api/status` answered while the MCP port
was unbound - and **passed against the unpatched payload**: the loop yields between the hook's return
and the task binding the port, so a request queued during the block is served in that gap. The
premise was wrong, and the probe now asserts the order inside the hook instead.

## Consequences

- A Run's wait no longer contains the MCP preparation. The warm pair went from the 7.014 s median
  above to **3.408 s** over five starts (3.404 / 3.508 / 3.408 / 3.427 / 3.305 s), and the last
  measured start's server log shows the first answer 53 ms after `Starting MCP server`, with the
  hook's import still running for seconds after it.
- MCP's port binds after `api/status` answers, as it already did; a Chat ask issued the moment Chat
  opens reaches an agent whose MCP server may still be loading. That window is measured on the tablet
  and settled by the item that owns Chat's first ask; the app's own readiness does not depend on it.
- The extension's failure handling is unchanged: `ExtensionManager.start_extension` logs a failed hook
  and the server serves with no tools.
- The bundled rootfs version moves to 28, so an existing Space re-extracts its image on its next
  start. Only its home, `/pkgs`, workspace and config survive that; anything installed under
  `/usr/local` - the Chat harnesses among it - is installed again from Space Settings.
- The other extensions' hooks are untouched. The persona manager's import and start hook are the next
  costs in the same boot, and they are their own item's work, not this one's.

**This forbids** blocking work in an extension's start hook where the app waits on an answer, raising
a client timeout as the repair for a blocked loop, and any second deferral or shim for the same load:
one substitution, documented here, gated by the probe. Superseded by [ADR-0242](0242-the-mcp-server-loads-on-first-demand-not-at-server-start.md):
the MCP preparation now leaves the server start altogether and runs on first demand, with its own
measurement and probes.
