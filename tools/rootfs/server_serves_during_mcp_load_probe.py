"""Proves the MCP extension stays unloaded at server start, loads on first demand, and leaves the loop.

Run at image build time, after the strip, against the real `jupyter_server` started with the image's
own config, so what it proves is what the device runs. `mcp_on_demand_patch.py` makes the extension's
start hook a log line, installs an authenticated `POST /api/mcp/start` trigger, and runs the same
preparation - import, server construction, middleware, tools - on a worker thread when a consumer
asks for it (ADR-0242).

The probe reads the server's own log and its sockets:

- after `api/status` answers, the MCP port is closed and the log carries no `Starting MCP server`;
- a `POST /api/mcp/start` without the server's token is refused and starts nothing;
- a token's `POST /api/mcp/start` answers 202 and the load begins; a second request does not start a
  second load;
- `200 GET /api/status` is answered between `Starting MCP server ... on port ...` and
  `Registering tool: ...` (the worker thread yields the loop), and the port binds afterwards.

`jupyter_server` records a request at DEBUG, which is why the server is started at that level below.
"""

import socket
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.request
from typing import IO

TOKEN = "server-serves-during-mcp-load-probe-token"
STARTUP_SECONDS = 180
POLL_SECONDS = 0.02
ATTEMPT_TIMEOUT_SECONDS = 0.5
# The start request must answer, but how fast is the host's business: under qemu on a loaded x86_64
# host the first POST took longer than ATTEMPT_TIMEOUT_SECONDS and failed the image build. Whether the
# server kept serving during the load is asserted from the log's order, not from this wait.
START_REQUEST_TIMEOUT_SECONDS = 60
ON_DEMAND = "MCP server starts on demand"
STARTED = "Starting MCP server"
ON_PORT = " on port "
PREPARED = "Registering tool: "
ANSWERED = " 200 GET /api/status "
BOUND = "✅ MCP server started on port"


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
            "--MCPServer.host=127.0.0.1",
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


def request_mcp_start(server_port: int, token: str | None) -> int:
    """POST `/api/mcp/start`, returning the HTTP status without reading a refusal as a crash."""
    headers = {"Authorization": f"token {token}"} if token is not None else {}
    request = urllib.request.Request(
        f"http://127.0.0.1:{server_port}/api/mcp/start",
        data=b"",
        method="POST",
        headers=headers,
    )
    try:
        with urllib.request.urlopen(request, timeout=START_REQUEST_TIMEOUT_SECONDS) as response:
            return int(response.status)
    except urllib.error.HTTPError as refused:
        return refused.code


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


def port_accepts(port: int) -> bool:
    with socket.socket() as attempt:
        attempt.settimeout(ATTEMPT_TIMEOUT_SECONDS)
        return attempt.connect_ex(("127.0.0.1", port)) == 0


def log_text(log_path: str) -> str:
    with open(log_path, encoding="utf-8", errors="replace") as log:
        return log.read()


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
    assert len(started) == 1, f"the server's log carried {len(started)} starts, expected exactly one load"
    assert prepared, f"the server's log carried no {PREPARED!r} line; expected a registered tool"
    assert answered, f"no {ANSWERED.strip()!r} line reached the server; expected the probe's request"
    if any(started[-1] < index < prepared[-1] for index in answered):
        return
    raise AssertionError(
        f"no api/status was answered while the extension loaded: the first answer is at line "
        f"{answered[0]} of the log, and the hook's start and its registration are at lines "
        f"{started[-1]} and {prepared[-1]}; expected a 200 GET /api/status between them"
    )


class StatusPoller:
    """Keeps asking `api/status` off the server's loop so one request lands during the load."""

    def __init__(self, server_port: int) -> None:
        self._server_port = server_port
        self._stop = threading.Event()
        self._thread = threading.Thread(target=self._run, daemon=True)

    def __enter__(self) -> "StatusPoller":
        self._thread.start()
        return self

    def __exit__(self, *_exc: object) -> None:
        self._stop.set()
        self._thread.join(timeout=5)

    def _run(self) -> None:
        while not self._stop.is_set():
            status_answered(self._server_port)
            self._stop.wait(POLL_SECONDS)


server_port = free_loopback_port()
mcp_port = free_loopback_port()
with tempfile.NamedTemporaryFile("w+", suffix=".log") as server_log:
    server = start_server(server_port, mcp_port, server_log)
    try:
        await_answered(server, server_port)
        time.sleep(0.5)
        assert port_accepts(mcp_port) is False, (
            f"the MCP port {mcp_port} accepted after server start, expected it to wait for a consumer"
        )
        assert STARTED not in log_text(server_log.name), "the MCP server started at server start"
        assert ON_DEMAND in log_text(server_log.name), f"the log did not say {ON_DEMAND!r}"

        tokenless = request_mcp_start(server_port, token=None)
        assert tokenless in (401, 403), f"a tokenless POST /api/mcp/start got HTTP {tokenless}, expected 401 or 403"
        assert port_accepts(mcp_port) is False, "a tokenless start request started the MCP server"
        assert STARTED not in log_text(server_log.name), "a tokenless start request began the load"

        with StatusPoller(server_port):
            first = request_mcp_start(server_port, token=TOKEN)
            second = request_mcp_start(server_port, token=TOKEN)
            assert first == 202, f"the token's POST /api/mcp/start got HTTP {first}, expected 202"
            assert second == 202, f"the second POST /api/mcp/start got HTTP {second}, expected 202"
            await_line(server_log.name, BOUND)
            deadline = time.monotonic() + 5.0
            while not port_accepts(mcp_port) and time.monotonic() < deadline:
                time.sleep(POLL_SECONDS)
            assert port_accepts(mcp_port), f"MCP port {mcp_port} did not accept after {BOUND!r}"
    finally:
        server.terminate()
        try:
            server.wait(timeout=30)
        except subprocess.TimeoutExpired:
            server.kill()
            server.wait()
        server_log.seek(0)
        output = server_log.read()
assert_answered_while_loading(output.splitlines())
print("MCP stayed unloaded at start, refused a tokenless trigger, and loaded on the token's request off-loop")
print(output)
