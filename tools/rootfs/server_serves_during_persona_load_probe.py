"""Proves the persona manager's load runs after the socket answers `api/status`.

Run at image build time, after the strip, against the real `jupyter_server` started with the image's
own config, so what it proves is what the device runs. `jupyter_server` imports every enabled
extension package and runs its `initialize()` before it binds, and only then awaits each extension's
`_start_jupyter_server_extension` hook
(`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`, `init_server_extensions` and
`load_server_extensions` before `init_httpserver`; `.../jupyter_server/extension/manager.py`,
`start_all_extensions` from `_post_start`). Until
`persona_manager_deferred_load_patch.py`, `jupyter_ai_persona_manager`'s package imported the chat
stack at module scope - 0.87 s on the tablet, the log's own
`Extension package jupyter_ai_persona_manager took 0.8728s to import` - and registered its settings
before the bind, so a Run waited for it.

The patch keeps the package import light and moves the rest into that post-bind hook, on a worker
thread. This probe reads the server's own log and asserts one order:

- `200 GET /api/status` - a request answered by the loop the app's readiness probe waits on;
- `Registered jupyter_ai_persona_manager server extension` - the end of the extension's own settings,
  which upstream writes from `initialize_settings`.

An answer on an earlier line than the registration is an answer the loop served while the extension
loaded. Unpatched, the registration is written before the socket is bound at all, so the first answer
can only come after it; that is the red this probe was written on.

`jupyter_server` records a request at DEBUG, which is why the server is started at that level below.
"""

import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
from typing import IO

TOKEN = "server-serves-during-persona-load-probe-token"
STARTUP_SECONDS = 180
POLL_SECONDS = 0.02
ATTEMPT_TIMEOUT_SECONDS = 0.5
REGISTERED = "Registered jupyter_ai_persona_manager server extension"
ANSWERED = " 200 GET /api/status "


def free_loopback_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return int(probe.getsockname()[1])


def start_server(server_port: int, log: IO[str]) -> subprocess.Popen[bytes]:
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


def lines_with(lines: list[str], marker: str) -> list[int]:
    return [index for index, line in enumerate(lines) if marker in line]


def assert_answered_before_registered(lines: list[str]) -> None:
    """The first answer sits on an earlier line than the registration.

    Example:
        >>> assert_answered_before_registered(log.splitlines())
    """

    answered = lines_with(lines, ANSWERED)
    registered = lines_with(lines, REGISTERED)
    assert registered, f"the server's log carried no {REGISTERED!r} line; expected the persona manager to initialize"
    assert answered, f"no {ANSWERED.strip()!r} line reached the server; expected the probe's request"
    if answered[0] < registered[-1]:
        return
    raise AssertionError(
        f"no api/status was answered before the persona manager registered: the first answer is at "
        f"line {answered[0]} of the log and the registration at line {registered[-1]}; expected the "
        f"answer first, which is what makes the extension's load leave the path a Run waits on"
    )


server_port = free_loopback_port()
with tempfile.NamedTemporaryFile("w+", suffix=".log") as server_log:
    server = start_server(server_port, server_log)
    try:
        await_answered(server, server_port)
        await_line(server_log.name, REGISTERED)
    finally:
        # The deferred loads run on executor threads, which the interpreter joins at shutdown; on a
        # slow host (an arm64 image under qemu) a graceful exit can outlast any useful bound, so the
        # probe stops it rather than waiting. Every asserted line has already been written and read.
        server.terminate()
        try:
            server.wait(timeout=30)
        except subprocess.TimeoutExpired:
            server.kill()
            server.wait(timeout=60)
        server_log.seek(0)
        output = server_log.read()
assert_answered_before_registered(output.splitlines())
print("api/status was answered before the persona manager registered")
print(output)
