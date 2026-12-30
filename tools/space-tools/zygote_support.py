"""Shared setup for the zygote and provisioner tests.

The shipped modules are APK assets under `assets/space-tools`; the tests copy the fake kernel
module beside them and load the provisioner against a small stand-in for jupyter_client, because
the host tooling has no jupyter_client installed.
"""

from __future__ import annotations

import importlib.util
import os
import shutil
import sys
import tempfile
import types
from typing import Any

from shipped_tools import SHIPPED_TOOLS_DIR

# Loading the shipped modules from assets must not leave __pycache__ beside files the APK packages.
sys.dont_write_bytecode = True

# Loading the shipped modules from assets must not leave __pycache__ inside the APK's asset tree.
sys.dont_write_bytecode = True

PROVISIONER_PATH = os.path.join(SHIPPED_TOOLS_DIR, "jupydroid_kernel_provisioner.py")
ZYGOTE_PATH = os.path.join(SHIPPED_TOOLS_DIR, "jupydroid_kernel_zygote.py")
FAKE_KERNEL_SOURCE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "zygote_fake_kernel.py")

DEFAULT_ARGV = [
    "/opt/gnu/python/bin/python3.12",
    "-m",
    "jupydroid_kernel",
    "-f",
    "/run/kernel-test.json",
    "--log-level=DEBUG",
]


def make_sandbox() -> tuple[tempfile.TemporaryDirectory[str], str, str]:
    """A temp root with the fake kernel import tree and an empty report directory."""
    root = tempfile.TemporaryDirectory(prefix="zygote-test-")
    modules = os.path.join(root.name, "modules")
    reports = os.path.join(root.name, "reports")
    os.makedirs(modules)
    os.makedirs(reports)
    shutil.copyfile(FAKE_KERNEL_SOURCE, os.path.join(modules, "jupydroid_kernel.py"))
    return root, modules, reports


def sandbox_env(modules: str, reports: str, label: str, extra: str = "") -> dict[str, str]:
    """The launch environment a fake kernel launch receives."""
    env = {
        "PYTHONPATH": os.pathsep.join([SHIPPED_TOOLS_DIR, modules]),
        "PYTHONDONTWRITEBYTECODE": "1",
        "ZYGOTE_TEST_REPORT_DIR": reports,
        "ZYGOTE_TEST_LABEL": label,
    }
    if extra:
        env["ZYGOTE_TEST_EXTRA"] = extra
    return env


def load_provisioner_module(provisioner_path: str = PROVISIONER_PATH) -> types.ModuleType:
    """Load the shipped provisioner against a fake jupyter_client LocalProvisioner."""

    class FakeLocalProvisioner:
        connection_info: dict[str, Any] = {}
        process: object | None = None
        pid: int | None = None
        pgid: int | None = None
        cwd: str | None = None
        fallback_calls: list[tuple[list[str], dict[str, Any]]] = []

        def __init__(self, **kwargs: Any) -> None:
            self.kwargs = kwargs
            self.connection_info = {"shell_port": 1, "transport": "ipc"}
            self.fallback_calls = []

        @property
        def has_process(self) -> bool:
            return self.process is not None

        async def launch_kernel(self, cmd: list[str], **kwargs: Any) -> dict[str, Any]:
            self.fallback_calls.append((list(cmd), dict(kwargs)))
            self.process = object()
            self.pid = 999999
            self.pgid = 999999
            self.cwd = kwargs.get("cwd")
            return self.connection_info

        async def poll(self) -> int | None:
            if self.process is None:
                return 0
            poll = getattr(self.process, "poll", None)
            if poll is None:
                return 0
            result = poll()
            return None if result is None else int(result)

        async def wait(self) -> int:
            if self.process is not None:
                while await self.poll() is None:
                    import asyncio

                    await asyncio.sleep(0.05)
                self.process = None
            return 0

        async def send_signal(self, signum: int) -> None:
            if self.process is not None:
                if self.pgid:
                    try:
                        os.killpg(self.pgid, signum)
                        return
                    except OSError:
                        pass
                self.process.send_signal(signum)  # type: ignore[attr-defined]

        async def kill(self, restart: bool = False) -> None:
            if self.process is not None:
                try:
                    await self.send_signal(9)
                except OSError:
                    pass

        async def terminate(self, restart: bool = False) -> None:
            if self.process is not None:
                try:
                    await self.send_signal(15)
                except OSError:
                    pass

    provisioning = types.ModuleType("jupyter_client.provisioning")
    provisioning.LocalProvisioner = FakeLocalProvisioner  # type: ignore[attr-defined]
    jupyter_client = types.ModuleType("jupyter_client")
    jupyter_client.provisioning = provisioning  # type: ignore[attr-defined]
    sys.modules["jupyter_client"] = jupyter_client
    sys.modules["jupyter_client.provisioning"] = provisioning

    spec = importlib.util.spec_from_file_location("jupydroid_kernel_provisioner_under_test", provisioner_path)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"could not load {provisioner_path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def load_zygote_module() -> types.ModuleType:
    """Load the shipped zygote module without running its main."""
    spec = importlib.util.spec_from_file_location("jupydroid_kernel_zygote_under_test", ZYGOTE_PATH)
    if spec is None or spec.loader is None:
        raise RuntimeError(f"could not load {ZYGOTE_PATH}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def stop_all(module: types.ModuleType) -> None:
    handles = getattr(module, "_ZYGOTES", {})
    for handle in list(handles.values()):
        handle.stop()
    handles.clear()
