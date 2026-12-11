"""Proves the MCP extension's load runs off the loop that answers `api/status`.

Run at image build time, after the strip, against the real `jupyter_server` started with the image's
own config, so what it proves is what the device runs. `jupyter_server` binds its socket and runs its
extension start hooks on the one loop that answers requests (`usr/lib/python3.12/site-packages/
jupyter_server/serverapp.py`, `start_ioloop` schedules `_post_start`, which awaits
`ExtensionManager.start_all_extensions` in `.../jupyter_server/extension/manager.py`). The MCP
extension's hook is the expensive one: importing its `MCPServer` loads fastmcp, uvicorn and starlette,
2.98 s on the tablet (`Starting MCP server` follows the import by exactly that gap in the server's own
log), and everything it does before it hands the server to a task - the import, the construction, the
middleware and the tool registration - ran on that loop until this probe's change.

`mcp_lazy_import_patch.py` runs that preparation on a worker thread and logs `Starting MCP server`
before it, so the loop answers while the worker loads. This probe reads three lines of the server's
own log and their order:

- `Starting MCP server '<name>' on port <p>` - the hook, on the loop, before the thread hop;
- `Registering tool: <name>` - inside the preparation, on the worker;
- `200 GET /api/status` - the loop answering a waiting request (`jupyter_server` records requests at
  DEBUG, which is why the server is started at that level below).

A request answered between the first two is a request the loop served while the extension loaded. If
the preparation ran on the loop, the first answer can only come after the registration, because the
hook yields nowhere in between; that is the red this probe was written on.
"""

import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from typing import IO

TOKEN = "server-serves-during-mcp-load-probe-token"
STARTUP_SECONDS = 180
POLL_SECONDS = 0.02
ATTEMPT_TIMEOUT_SECONDS = 0.5
STARTED = "Starting MCP server"
ON_PORT = " on port "
PREPARED = "Registering tool: "
ANSWERED = " 200 GET /api/status "


def free_loopback_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return int(probe.getsockname()[1])


def start_server(server_port: int, mcp_port: int, log: IO[str]) -> subprocess.Popen[bytes]:
    return subprocess.Popen(
        [
            "python3",
            "-m",
            "jupyter_server",
            "--allow-root",
            "--ServerApp.ip=127.0.0.1",
            f"--ServerApp.port={server_port}",
            "--ServerApp.port_retries=0",
            "--ServerApp.root_dir=/tmp",
            # `jupyter_server` records a request at DEBUG, and the answer's place in the log is what
            # this probe asserts.
            "--ServerApp.log_level=DEBUG",
            f"--IdentityProvider.token={TOKEN}",
            f"--MCPExtensionApp.mcp_port={mcp_port}",
        ],
        stdout=log,
        stderr=subprocess.STDOUT,
    )


def status_answered(server_port: int) -> bool:
    """One `GET api/status` with the server's token: true only for a 2xx."""

    request = urllib.request.Request(
        f"http://127.0.0.1:{server_port}/api/status",
        headers={"Authorization": f"token {TOKEN}"},
    )
    try:
        with urllib.request.urlopen(request, timeout=ATTEMPT_TIMEOUT_SECONDS) as response:
            return 200 <= int(response.status) < 300
    except (urllib.error.URLError, TimeoutError):
        return False


def await_answered(server: subprocess.Popen[bytes], server_port: int) -> None:
    """Ask `api/status` until it answers once, bounded by STARTUP_SECONDS."""

    deadline = time.monotonic() + STARTUP_SECONDS
    while time.monotonic() < deadline:
        if server.poll() is not None:
            raise AssertionError(f"jupyter_server exited with {server.returncode} before answering")
        if status_answered(server_port):
            return
        time.sleep(POLL_SECONDS)
    raise AssertionError(f"api/status did not answer within {STARTUP_SECONDS} s")


def await_line(log_path: str, marker: str) -> None:
    """Wait until the server's log carries `marker`, bounded by STARTUP_SECONDS."""

    deadline = time.monotonic() + STARTUP_SECONDS
    while time.monotonic() < deadline:
        with open(log_path, encoding="utf-8", errors="replace") as log:
            if marker in log.read():
                return
        time.sleep(POLL_SECONDS)
    raise AssertionError(f"the server's log carried no {marker!r} within {STARTUP_SECONDS} s")


def served_answers(lines: list[str]) -> list[int]:
    return [index for index, line in enumerate(lines) if ANSWERED in line]


def assert_answered_while_loading(lines: list[str]) -> None:
    """The first answer sits between the hook's start and its registration.

    Example:
        >>> assert_answered_while_loading(log.splitlines())
    """

    started = [index for index, line in enumerate(lines) if STARTED in line and ON_PORT in line]
    prepared = [index for index, line in enumerate(lines) if PREPARED in line]
    answered = served_answers(lines)
    assert started, f"the server's log carried no {STARTED!r} … {ON_PORT!r} line; expected the extension to start"
    assert prepared, f"the server's log carried no {PREPARED!r} line; expected a registered tool"
    assert answered, f"no {ANSWERED.strip()!r} line reached the server; expected the probe's request"
    if any(started[-1] < index < prepared[-1] for index in answered):
        return
    raise AssertionError(
        f"no api/status was answered while the extension loaded: the first answer is at line "
        f"{answered[0]} of the log, and the hook's start and its registration are at lines "
        f"{started[-1]} and {prepared[-1]}; expected a 200 GET /api/status between them"
    )


server_port = free_loopback_port()
mcp_port = free_loopback_port()
with tempfile.NamedTemporaryFile("w+", suffix=".log") as server_log:
    server = start_server(server_port, mcp_port, server_log)
    try:
        await_answered(server, server_port)
        await_line(server_log.name, "✅ MCP server started on port")
    finally:
        server.terminate()
        server.wait(timeout=30)
        server_log.seek(0)
        output = server_log.read()
assert_answered_while_loading(output.splitlines())
print("api/status was answered between the MCP hook's start and its tool registration")
print(output)
