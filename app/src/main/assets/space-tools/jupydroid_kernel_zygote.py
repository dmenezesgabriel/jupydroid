"""Pre-imported kernel zygote: forks a fresh kernel process per launch, sharing COW pages.

Run by the gnu interpreter in the kernel environment once per server (started lazily by
jupydroid_kernel_provisioner on the first default-kernel launch). It imports jupydroid_kernel,
then serves newline-delimited JSON fork requests on a loopback socket with a per-process token.
A request carries the resolved kernel argv, cwd, launch env and server pid; the child starts a new
session, applies them, reseeds Python's random module, watches the original server pid so it exits
with the server, and runs JupydroidKernelApp.launch_instance(). A parent-death pipe on stdin makes
the zygote exit when the server process goes away.
"""

from __future__ import annotations

import contextlib
import hmac
import json
import os
import random
import select
import socket
import sys
import threading
import time
import traceback
from typing import Any, TypedDict, cast

import jupydroid_kernel

# The cwd Python put in sys.path[0] for `-m`; each child replaces it with its own working directory
# so `import mymodule` resolves beside the notebook it was launched from, as a fresh process would.
_START_CWD = os.getcwd()


class ForkRequest(TypedDict):
    """One launch request from the provisioner."""

    token: str
    argv: list[str]
    cwd: str
    env: dict[str, str]
    server_pid: int


def _log(message: str) -> None:
    print(f"[jupydroid-kernel-zygote {os.getpid()}] {message}", file=sys.stderr, flush=True)


def _reap() -> None:
    while True:
        try:
            pid, _ = os.waitpid(-1, os.WNOHANG)
        except ChildProcessError:
            return
        if pid == 0:
            return


def _require_string(value: object, name: str) -> str:
    if not isinstance(value, str):
        raise ValueError(f"{name} must be a string, got {value!r}")
    return value


def _decode_request(line: bytes) -> dict[str, object]:
    raw: object = json.loads(line)
    if not isinstance(raw, dict):
        raise ValueError(f"request must be a JSON object, got {type(raw).__name__}")
    return {str(key): value for key, value in raw.items()}


def _parse_request(raw: dict[str, object]) -> ForkRequest:
    token = _require_string(raw.get("token"), "token")
    raw_argv = raw.get("argv")
    if not isinstance(raw_argv, list) or not all(isinstance(entry, str) for entry in raw_argv):
        raise ValueError("argv must be a list of strings")
    cwd = _require_string(raw.get("cwd"), "cwd")
    raw_env = raw.get("env")
    if not isinstance(raw_env, dict) or not all(
        isinstance(key, str) and isinstance(value, str) for key, value in raw_env.items()
    ):
        raise ValueError("env must be an object of strings")
    server_pid = raw.get("server_pid")
    if isinstance(server_pid, bool) or not isinstance(server_pid, int) or server_pid <= 0:
        raise ValueError(f"server_pid must be a positive integer, got {server_pid!r}")
    return {
        "token": token,
        "argv": cast(list[str], raw_argv),
        "cwd": cwd,
        "env": cast(dict[str, str], raw_env),
        "server_pid": server_pid,
    }


def _pid_alive(pid: int) -> bool:
    try:
        with open(f"/proc/{pid}/stat", encoding="ascii") as stat_file:
            state = stat_file.read().rsplit(")", 1)[1].split()[0]
    except (OSError, IndexError):
        return False
    return state not in {"Z", "X", "x"}


def _watch_server(server_pid: int) -> None:
    while _pid_alive(server_pid):
        time.sleep(0.2)
    _log(f"server {server_pid} gone; exiting")
    os._exit(143)


def _read_request(conn: socket.socket) -> bytes | None:
    conn.settimeout(5.0)
    chunks = b""
    while b"\n" not in chunks and len(chunks) < 1024 * 1024:
        chunk = conn.recv(65536)
        if not chunk:
            break
        chunks += chunk
    if not chunks:
        return None
    return chunks.split(b"\n", 1)[0]


def _serve_child(conn: socket.socket, request: ForkRequest) -> None:
    """Runs in the forked child: never returns to the zygote loop."""
    exit_code = 0
    try:
        conn.close()
        os.setsid()
        cwd = request["cwd"]
        os.chdir(cwd)
        os.environ.clear()
        os.environ.update(request["env"])
        if sys.path and sys.path[0] == _START_CWD:
            sys.path[0] = cwd
        else:
            sys.path = [cwd if entry == _START_CWD else entry for entry in sys.path]
        sys.argv = list(request["argv"])
        random.seed()
        threading.Thread(
            target=_watch_server,
            args=(request["server_pid"],),
            name="jupydroid-server-watch",
            daemon=True,
        ).start()
        try:
            jupydroid_kernel.JupydroidKernelApp.launch_instance()
        except SystemExit as stop:
            code = stop.code
            if isinstance(code, int):
                exit_code = code
            else:
                exit_code = 0 if code is None else 1
        except BaseException:
            traceback.print_exc()
            exit_code = 1
    finally:
        with contextlib.suppress(Exception):
            sys.stdout.flush()
            sys.stderr.flush()
        os._exit(exit_code)


def _handle(listener: socket.socket, conn: socket.socket, expected_token: str) -> None:
    try:
        line = _read_request(conn)
        if line is None:
            return
        try:
            raw = _decode_request(line)
        except ValueError as error:
            conn.sendall((json.dumps({"error": str(error)}) + "\n").encode())
            return
        raw_token = raw.get("token")
        if not isinstance(raw_token, str) or not hmac.compare_digest(raw_token, expected_token):
            conn.sendall((json.dumps({"error": "token"}) + "\n").encode())
            return
        try:
            request = _parse_request(raw)
        except ValueError as error:
            conn.sendall((json.dumps({"error": str(error)}) + "\n").encode())
            return
        threads = threading.active_count()
        if threads != 1:
            conn.sendall((json.dumps({"error": f"zygote has {threads} threads"}) + "\n").encode())
            return
        pid = os.fork()
        if pid == 0:
            listener.close()
            _serve_child(conn, request)
            os._exit(0)
        conn.sendall((json.dumps({"pid": pid}) + "\n").encode())
    except Exception as error:  # report to the provisioner instead of dying
        try:
            conn.sendall((json.dumps({"error": str(error)}) + "\n").encode())
        except OSError:
            pass
    finally:
        try:
            conn.close()
        except OSError:
            pass


def main() -> None:
    port = int(os.environ["JUPYDROID_ZYGOTE_PORT"])
    token = os.environ.get("JUPYDROID_ZYGOTE_TOKEN", "")
    if not token:
        raise SystemExit("JUPYDROID_ZYGOTE_TOKEN is required")
    threads = threading.active_count()
    if threads != 1:
        raise SystemExit(f"refusing to fork with {threads} threads: {threading.enumerate()}")
    listener = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    listener.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    listener.bind(("127.0.0.1", port))
    listener.listen(16)
    _log(f"ready port={port} pid={os.getpid()} threads={threading.active_count()}")
    try:
        while True:
            watch: list[Any] = [listener, 0]
            readable, _, _ = select.select(watch, [], [], 0.5)
            if 0 in readable:
                if not os.read(0, 4096):
                    _log("parent closed stdin; exiting")
                    return
            if listener in readable:
                conn, _ = listener.accept()
                try:
                    _handle(listener, conn, token)
                except Exception:
                    traceback.print_exc()
            _reap()
    finally:
        listener.close()
        _reap()


if __name__ == "__main__":
    main()
