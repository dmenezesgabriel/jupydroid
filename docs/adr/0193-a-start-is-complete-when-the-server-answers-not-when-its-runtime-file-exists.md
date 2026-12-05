# ADR-0193 — A start is complete when the server answers, not when its runtime file exists

Status: accepted
Date: 2026-12-05

## Context

`jupyter_server` writes `jpserver-<pid>.json` inside `start_app`, *before* it starts the event loop
at all. The extension start hooks are then awaited in the loop's first callback
(`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py` `write_server_info_file`,
`_post_start` → `extension_manager.start_all_extensions`), and the last of them here is
`jupyter_server_mcp`, which binds port 3001 and registers its tools. Until they finish, the socket
accepts connections — the kernel's backlog does that — but the single-threaded loop reads nothing.
On `SM-X216B` a freshly installed app's server wrote its file at 15:01:38 and registered its last
MCP tool at 15:01:45; the first `POST /api/sessions` was answered 200 ms after OkHttp's default 10 s
read timeout had already closed the socket.

The launcher called that file a start. `awaitConnection` polled `JupyterRuntimeFile.read` and
returned the connection the moment the JSON parsed, so "a port is announced" was reported to the
app and to the device tests as "the server is up". The app's next step after a start is a kernel
start, so the defect landed on the first real request; the device tests that assert
`api/status` right after a start hit the same window (`PerSpaceRuntimeDeviceTest`,
`ProotRuntimeProbeDeviceTest`).

The references do not gate on a file. vscode-jupyter validates a server by listing its kernels and
kernelspecs — a request that has to be answered — and a raw kernel by its port becoming used
(`vscode-jupyter@f01d80ca0aa0dfdfa1d2e10a08943e12b776d155
src/kernels/jupyter/connection/jupyterConnection.ts` `validateRemoteUri`; 
`src/kernels/raw/launcher/kernelProcess.node.ts` `waitUntilUsed`). winlator closes its preloader
when the first X window maps, an outcome rather than a file
(`winlator@fb66541b93a4eb3ee585a433b4c7b20544d58e40
app/app/src/main/java/com/winlator/XServerDisplayActivity.java`). JupyterLab has no server lifecycle
at all: its server is external and a failed request becomes a `NetworkError`.

## Decision drivers

- The gate must be of the thing the app does next — an HTTP request — not of a file that precedes it.
- No unbounded silent wait: every attempt needs its own budget, or one blocked loop consumes the
  whole start timeout ([ADR-0026](0026-a-terminal-is-ready-when-setup-arrives.md) is the same rule
  for a terminal's `setup`).
- One start budget, already 60 s, must stay the outer bound.
- Raising OkHttp's read timeout would hide the early gate rather than remove it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Poll the runtime file (the status quo) | cheap, already written | opens the gate seconds before the loop serves |
| One `GET api/status` under the default 10 s read timeout | one line | a blocked loop makes every attempt cost 10 s and the start no faster than the client that failed |
| List kernels and kernelspecs, vscode-jupyter's shape | one request proves the service works | heavier, and it asks a question the app has not asked yet |
| `GET api/status`, retried with a short per-attempt budget | the runtime's own health endpoint; a blocked attempt ends in 1 s and is retried | one endpoint's answer is the definition of ready |
| Raise the OkHttp timeouts | no new code | the first request still starts before the server serves; the defect moves |

## Decision

`ServingProbe.answers(server)` asks `GET api/status` with the server's own token and answers true
only for a 2xx. One attempt is bounded by a 1 s `callTimeout` on a client derived from the
launcher's (`newBuilder()`, so the injected client is never mutated).

`JupyterServerLauncher.awaitConnection` polls the file and the probe together every 100 ms inside
the existing `START_TIMEOUT`: a file's port is announced, then the probe is asked, and the start
returns only on an answer. The Proot device test's own await uses the same predicate.

**This forbids** treating `JupyterRuntimeFile.read` as readiness anywhere, and treating a live
process as readiness anywhere: a server whose port never answers fails the start with its log tail.
It also forbids raising the read timeout as the repair.

## Consequences

- A JVM test's fake server that reports a port must be answered by a real HTTP server — the fakes
  now go through `AnsweringMockServer`, and `JupyterServerLauncherSpaceTest` gains the test that a
  reported-but-silent port fails the start.
- Run on a cold start returns when the server serves, which is later than it used to return. That is
  the point: the Space is reported running when it is.
- A server that answers an error (403/500) is not serving yet; the start keeps waiting until its
  budget ends.
