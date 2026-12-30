"""Kernel provisioner that asks a pre-imported zygote process to fork each kernel.

Registered as the ``jupydroid-zygote`` entry point of the ``jupyter_client.kernel_provisioners``
group (``jupydroid_kernel_provisioner.entry_points.txt``, installed as the dist-info
``entry_points.txt`` in the Space). For the default gnu kernel spec (interpreter plus
``-m jupydroid_kernel -f <connection_file>``) it keeps one zygote per interpreter/environment key
and asks it to fork; any other spec (a venv, an environment registered with ``-c``, or another
kernel module) and a Space whose user base carries its own ``ipykernel`` fall back to
``LocalProvisioner``. The zygote's stdin pipe is held by the server process, so the zygote exits
when the server does.
"""

from __future__ import annotations

import asyncio
import glob
import json
import os
import secrets
import signal
import socket
import subprocess
import sys
import time
from typing import Any

from jupyter_client.provisioning import LocalProvisioner

_ZYGOTES: dict[tuple[str, tuple[str, ...]], ZygoteHandle] = {}
_LAUNCH_LOCK = asyncio.Lock()
_TOKEN_ENV = "JUPYDROID_ZYGOTE_TOKEN"
_PORT_ENV = "JUPYDROID_ZYGOTE_PORT"
_ZYGOTE_MODULE = "jupydroid_kernel_zygote"
_ZYGOTE_MODULE_DIRNAME = "jupydroid_zygote"
_ENV_KEY_VARS = (
    "PYTHONUSERBASE",
    "PYTHONPATH",
    "LD_PRELOAD",
    "PATH",
    "PROOT_SIGSYS_ENOSYS",
    "HOME",
    "TMPDIR",
)
_READY_TIMEOUT = 60.0
_CONNECT_TIMEOUT = 5.0
_FORK_TIMEOUT = 10.0
_KERNEL_MODULE = "jupydroid_kernel"


def _log(message: str) -> None:
    print(f"[jupydroid-kernel-provisioner {os.getpid()}] {message}", file=sys.stderr, flush=True)


class ZygoteChildProcess:
    """A kernel that is a zygote child, not a child of the server: poll `/proc` instead of waitpid."""

    def __init__(self, pid: int) -> None:
        self.pid = pid
        self.stdin: None = None
        self.stdout: None = None
        self.stderr: None = None

    def poll(self) -> int | None:
        """`0` once the kernel is gone or a zombie, `None` while it is still running."""
        try:
            with open(f"/proc/{self.pid}/stat", encoding="ascii") as stat_file:
                state = stat_file.read().rsplit(")", 1)[1].split()[0]
        except (OSError, IndexError):
            return 0
        if state in {"Z", "X", "x"}:
            return 0
        return None

    def wait(self) -> int:
        while self.poll() is None:
            time.sleep(0.05)
        return 0

    def send_signal(self, signum: int) -> None:
        if self.poll() is not None:
            return
        try:
            os.kill(self.pid, signum)
        except ProcessLookupError:
            pass

    def kill(self) -> None:
        self.send_signal(signal.SIGKILL)

    def terminate(self) -> None:
        self.send_signal(signal.SIGTERM)


def _zygote_launch_env(env: dict[str, str]) -> dict[str, str]:
    """The launch env with the per-Space zygote module directory on PYTHONPATH.

    The provisioner and its dist-info live in the Space's server site-packages; the zygote module
    sits in a `jupydroid_zygote` directory beside them because the gnu interpreter's own
    site-packages is inside the read-only shared payload (ADR-0238).
    """
    module_dir = os.path.join(os.path.dirname(os.path.abspath(__file__)), _ZYGOTE_MODULE_DIRNAME)
    existing = [entry for entry in env.get("PYTHONPATH", "").split(os.pathsep) if entry]
    if module_dir not in existing:
        existing.insert(0, module_dir)
    return {**env, "PYTHONPATH": os.pathsep.join(existing)}


class ZygoteHandle:
    """One running zygote process and its loopback control socket."""

    def __init__(
        self,
        interpreter: str,
        env: dict[str, str],
        cwd: str,
        stdout: Any,
        stderr: Any,
    ) -> None:
        self.interpreter = interpreter
        self.port = _free_port()
        self.token = secrets.token_hex(16)
        child_env = _zygote_launch_env(env)
        child_env[_PORT_ENV] = str(self.port)
        child_env[_TOKEN_ENV] = self.token
        self.process: subprocess.Popen[bytes] = subprocess.Popen(
            [interpreter, "-m", _ZYGOTE_MODULE],
            env=child_env,
            cwd=cwd,
            stdin=subprocess.PIPE,
            stdout=stdout,
            stderr=stderr,
            start_new_session=True,
            close_fds=True,
        )

    async def wait_ready(self, timeout: float = _READY_TIMEOUT) -> None:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            if self.process.poll() is not None:
                raise RuntimeError(f"zygote exited {self.process.returncode} before listening")
            try:
                _reader, writer = await asyncio.open_connection("127.0.0.1", self.port)
            except OSError:
                await asyncio.sleep(0.02)
                continue
            writer.close()
            try:
                await writer.wait_closed()
            except OSError:
                pass
            return
        raise TimeoutError(f"zygote {self.process.pid} did not listen on port {self.port} within {timeout}s")

    async def fork(self, argv: list[str], cwd: str, env: dict[str, str]) -> int:
        request = {"token": self.token, "argv": argv, "cwd": cwd, "env": env, "server_pid": os.getpid()}
        reader, writer = await asyncio.wait_for(
            asyncio.open_connection("127.0.0.1", self.port), timeout=_CONNECT_TIMEOUT
        )
        try:
            writer.write((json.dumps(request) + "\n").encode())
            await writer.drain()
            line = await asyncio.wait_for(reader.readline(), timeout=_FORK_TIMEOUT)
        finally:
            writer.close()
            try:
                await writer.wait_closed()
            except OSError:
                pass
        if not line:
            raise RuntimeError("zygote closed the connection without an answer")
        answer: object = json.loads(line)
        if not isinstance(answer, dict) or "pid" not in answer:
            raise RuntimeError(f"zygote refused fork: {answer}")
        raw_pid = answer["pid"]
        if isinstance(raw_pid, bool) or not isinstance(raw_pid, int):
            raise RuntimeError(f"zygote returned a non-integer pid: {raw_pid!r}")
        return raw_pid

    def alive(self) -> bool:
        return self.process.poll() is None

    def stop(self) -> None:
        stdin = self.process.stdin
        if stdin is not None:
            try:
                stdin.close()
            except OSError:
                pass
        if self.process.poll() is not None:
            return
        try:
            os.killpg(self.process.pid, signal.SIGTERM)
        except OSError:
            pass
        try:
            self.process.wait(timeout=1.0)
        except subprocess.TimeoutExpired:
            try:
                self.process.kill()
            except OSError:
                pass


def _free_port() -> int:
    sock = socket.socket()
    sock.bind(("127.0.0.1", 0))
    port = int(sock.getsockname()[1])
    sock.close()
    return port


def _zygote_key(cmd: list[str], env: dict[str, str]) -> tuple[str, tuple[str, ...]]:
    return (cmd[0], tuple(env.get(name, "") for name in _ENV_KEY_VARS))


def _user_ipykernel_present(env: dict[str, str]) -> bool:
    """Whether the user base shadows the image's ipykernel with an install of its own."""
    userbase = env.get("PYTHONUSERBASE", "")
    if not userbase:
        return False
    for site in glob.glob(os.path.join(userbase, "lib", "python*", "site-packages")):
        try:
            entries = os.listdir(site)
        except OSError:
            continue
        for entry in entries:
            if entry in {"ipykernel", "ipykernel.py"}:
                return True
            if entry.startswith("ipykernel-") and entry.endswith((".dist-info", ".egg-info")):
                return True
    return False


class JupydroidZygoteProvisioner(LocalProvisioner):
    """LocalProvisioner that forks the default kernel from a pre-imported zygote."""

    async def launch_kernel(self, cmd: list[str], **kwargs: Any) -> Any:
        if not self._zygote_applies(cmd):
            return await super().launch_kernel(cmd, **kwargs)
        raw_env = kwargs.get("env")
        env: dict[str, str] = dict(raw_env if raw_env is not None else os.environ)
        if _user_ipykernel_present(env):
            return await super().launch_kernel(cmd, **kwargs)
        cwd = str(kwargs.get("cwd") or os.getcwd())
        stdout = kwargs.get("stdout")
        stderr = kwargs.get("stderr")
        child_argv = [cmd[0]] + cmd[3:]
        async with _LAUNCH_LOCK:
            pid = await self._fork_or_none(cmd[0], env, cwd, stdout, stderr, child_argv)
        if pid is None:
            return await super().launch_kernel(cmd, **kwargs)
        self.pid = pid
        self.pgid = pid
        self.cwd = cwd
        self.process = ZygoteChildProcess(pid)
        return self.connection_info

    async def _fork_or_none(
        self,
        interpreter: str,
        env: dict[str, str],
        cwd: str,
        stdout: Any,
        stderr: Any,
        child_argv: list[str],
    ) -> int | None:
        key = _zygote_key([interpreter], env)
        handle = _ZYGOTES.get(key)
        if handle is None or not handle.alive():
            handle = await self._start_handle(key, interpreter, env, cwd, stdout, stderr)
            if handle is None:
                return None
        try:
            return await handle.fork(child_argv, cwd, env)
        except Exception as failure:
            _log(f"fork failed ({failure}); replacing the zygote")
            self._discard(key, handle)
        handle = await self._start_handle(key, interpreter, env, cwd, stdout, stderr)
        if handle is None:
            return None
        try:
            return await handle.fork(child_argv, cwd, env)
        except Exception as failure:
            _log(f"fresh zygote fork failed ({failure}); falling back to LocalProvisioner")
            self._discard(key, handle)
            return None

    async def _start_handle(
        self,
        key: tuple[str, tuple[str, ...]],
        interpreter: str,
        env: dict[str, str],
        cwd: str,
        stdout: Any,
        stderr: Any,
    ) -> ZygoteHandle | None:
        try:
            handle = ZygoteHandle(interpreter, env, cwd, stdout, stderr)
        except OSError as failure:
            _log(f"could not start zygote: {failure}")
            return None
        try:
            await handle.wait_ready()
        except Exception as failure:
            _log(f"zygote not ready ({failure}); falling back to LocalProvisioner")
            handle.stop()
            return None
        _ZYGOTES[key] = handle
        return handle

    @staticmethod
    def _discard(key: tuple[str, tuple[str, ...]], handle: ZygoteHandle) -> None:
        handle.stop()
        if _ZYGOTES.get(key) is handle:
            del _ZYGOTES[key]

    @staticmethod
    def _zygote_applies(cmd: list[str]) -> bool:
        return len(cmd) >= 4 and cmd[1] == "-m" and cmd[2] == _KERNEL_MODULE and cmd[3] == "-f"
