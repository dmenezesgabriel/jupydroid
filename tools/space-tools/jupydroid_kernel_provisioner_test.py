#!/usr/bin/env python3
"""The shipped kernel provisioner, exercised against a real zygote process and forked fake kernels."""

from __future__ import annotations

import asyncio
import json
import os
import shutil
import signal
import subprocess
import sys
import time
import unittest
from typing import Any

from zygote_support import (
    DEFAULT_ARGV,
    PROVISIONER_PATH,
    ZYGOTE_PATH,
    load_provisioner_module,
    make_sandbox,
    sandbox_env,
    stop_all,
)


def wait_for_file(path: str, timeout: float = 10.0) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if os.path.exists(path):
            return
        time.sleep(0.02)
    raise AssertionError(f"timed out waiting for {path}")


def read_json(path: str) -> dict[str, Any]:
    wait_for_file(path)
    with open(path, encoding="utf-8") as handle:
        return dict(json.load(handle))


def pid_alive(pid: int) -> bool:
    try:
        with open(f"/proc/{pid}/stat", encoding="ascii") as handle:
            state = handle.read().rsplit(")", 1)[1].split()[0]
    except OSError, IndexError:
        return False
    return state not in {"Z", "X", "x"}


def wait_until(predicate: Any, timeout: float = 5.0) -> None:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        if predicate():
            return
        time.sleep(0.05)
    raise AssertionError("condition did not become true within the timeout")


_SERVER_HELPER = r"""
import asyncio, json, os, subprocess, sys
from zygote_support import DEFAULT_ARGV, load_provisioner_module, sandbox_env

async def main():
    module = load_provisioner_module()
    provisioner = module.JupydroidZygoteProvisioner()
    env = sandbox_env(os.environ["ZYGOTE_TEST_MODULES"], os.environ["ZYGOTE_TEST_REPORTS"], "server-death")
    env["ZYGOTE_TEST_SLEEP"] = "30"
    cmd = list(DEFAULT_ARGV)
    cmd[0] = sys.executable
    await provisioner.launch_kernel(
        cmd, env=env, cwd=os.environ["ZYGOTE_TEST_CWD"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    handle = module._ZYGOTES[next(iter(module._ZYGOTES))]
    status = {"server_pid": os.getpid(), "child_pid": provisioner.pid, "zygote_pid": handle.process.pid}
    path = os.environ["ZYGOTE_TEST_STATUS"]
    with open(path + ".tmp", "w", encoding="utf-8") as sink:
        json.dump(status, sink)
    os.replace(path + ".tmp", path)
    try:
        while True:
            await asyncio.sleep(1)
    finally:
        handle.stop()

asyncio.run(main())
"""


class ProvisionerTestCase(unittest.IsolatedAsyncioTestCase):
    def setUp(self) -> None:
        self.root, self.modules, self.reports = make_sandbox()
        self.addCleanup(self.root.cleanup)
        self.module = load_provisioner_module()
        self.addCleanup(self.cleanup_children)
        self.addCleanup(stop_all, self.module)
        self.made_provisioner = []

    def cleanup_children(self) -> None:
        for pid in self.made_provisioner:
            try:
                os.kill(pid, signal.SIGKILL)
            except OSError:
                pass

    def new_provisioner(self) -> Any:
        provisioner = self.module.JupydroidZygoteProvisioner()
        return provisioner

    def cmd_for(self, label: str, connection_name: str | None = None) -> list[str]:
        argv = list(DEFAULT_ARGV)
        argv[4] = f"/run/kernel-{connection_name or label}.json"
        argv[0] = sys.executable
        return argv

    async def launch(
        self,
        provisioner: Any,
        label: str,
        *,
        cmd: list[str] | None = None,
        cwd: str | None = None,
        extra_env: dict[str, str] | None = None,
    ) -> int:
        env = sandbox_env(self.modules, self.reports, label)
        if extra_env:
            env.update(extra_env)
        workdir = cwd or self.root.name
        await provisioner.launch_kernel(
            cmd or self.cmd_for(label),
            env=env,
            cwd=workdir,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        pid = int(provisioner.pid)
        self.made_provisioner.append(pid)
        return pid

    async def test_defaultGnuKernelLaunchForksFromAZygote(self) -> None:
        provisioner = self.new_provisioner()

        pid = await self.launch(provisioner, "k1")
        record = read_json(os.path.join(self.reports, "k1.json"))

        self.assertEqual([], provisioner.fallback_calls)
        self.assertEqual(pid, record["pid"])
        self.assertIsInstance(provisioner.process, self.module.ZygoteChildProcess)
        self.assertEqual(pid, provisioner.pgid)
        self.assertEqual(pid, record["sid"])
        self.assertEqual(pid, record["pgid"])
        self.assertEqual(self.root.name, record["cwd"])
        self.assertEqual(self.root.name, record["sys_path0"])
        self.assertEqual([sys.executable, "-f", "/run/kernel-k1.json", "--log-level=DEBUG"], record["argv"])
        self.assertEqual(sys.executable, record["argv0"])
        self.assertEqual("k1", record["env_label"])
        self.assertEqual([], record["has_zygote_env"])
        self.assertEqual("mutated-by-k1", record["global_after"])

    async def test_zygoteModuleComesFromThePerSpaceDirectoryBesideTheProvisioner(self) -> None:
        # The gnu site-packages is a read-only shared store now, so the zygote module lives in a
        # per-Space directory beside the server's provisioner and the provisioner adds it to the
        # zygote's PYTHONPATH. The gnu interpreter's env carries no shipped tools path here.
        site_packages = os.path.join(self.root.name, "usr", "lib", "python3.12", "site-packages")
        zygote_dir = os.path.join(site_packages, "jupydroid_zygote")
        os.makedirs(zygote_dir)
        provisioner_path = os.path.join(site_packages, "jupydroid_kernel_provisioner.py")
        shutil.copyfile(PROVISIONER_PATH, provisioner_path)
        shutil.copyfile(ZYGOTE_PATH, os.path.join(zygote_dir, "jupydroid_kernel_zygote.py"))
        module = load_provisioner_module(provisioner_path)
        self.addCleanup(stop_all, module)
        provisioner = module.JupydroidZygoteProvisioner()
        env = sandbox_env(self.modules, self.reports, "per-space")
        env["PYTHONPATH"] = self.modules

        await provisioner.launch_kernel(
            self.cmd_for("per-space"),
            env=env,
            cwd=self.root.name,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        self.made_provisioner.append(int(provisioner.pid))
        record = read_json(os.path.join(self.reports, "per-space.json"))

        self.assertEqual([], provisioner.fallback_calls)
        self.assertEqual(int(provisioner.pid), record["pid"])

    async def test_twoKernelsAreFullyIndependent(self) -> None:
        first = self.new_provisioner()
        second = self.new_provisioner()
        cwd_a = os.path.join(self.root.name, "dir-a")
        cwd_b = os.path.join(self.root.name, "dir-b")
        os.makedirs(cwd_a)
        os.makedirs(cwd_b)

        pid_a = await self.launch(first, "a", cwd=cwd_a, extra_env={"ZYGOTE_TEST_EXTRA": "alpha"})
        pid_b = await self.launch(second, "b", cwd=cwd_b, extra_env={"ZYGOTE_TEST_EXTRA": "beta"})

        record_a = read_json(os.path.join(self.reports, "a.json"))
        record_b = read_json(os.path.join(self.reports, "b.json"))
        self.assertNotEqual(pid_a, pid_b)
        self.assertEqual([], first.fallback_calls)
        self.assertEqual([], second.fallback_calls)
        self.assertEqual("alpha", record_a["env_extra"])
        self.assertEqual("beta", record_b["env_extra"])
        self.assertEqual(cwd_a, record_a["cwd"])
        self.assertEqual(cwd_b, record_b["cwd"])
        self.assertEqual(cwd_a, record_a["sys_path0"])
        self.assertEqual(cwd_b, record_b["sys_path0"])
        self.assertIn("/run/kernel-a.json", record_a["argv"])
        self.assertIn("/run/kernel-b.json", record_b["argv"])
        self.assertEqual("imported", record_b["global_before"])
        self.assertNotEqual(record_a["random"], record_b["random"])

    async def test_sigintReachesTheForkedKernelWithoutTouchingTheNextOne(self) -> None:
        first = self.new_provisioner()
        second = self.new_provisioner()
        await self.launch(first, "int-a", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        await self.launch(second, "int-b", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "int-a.ready"))
        wait_for_file(os.path.join(self.reports, "int-b.ready"))

        await first.send_signal(signal.SIGINT)

        wait_for_file(os.path.join(self.reports, "int-a.int"))
        await self.await_exit(first)
        self.assertIsNone(await second.poll())
        third = self.new_provisioner()
        await self.launch(third, "int-c")
        read_json(os.path.join(self.reports, "int-c.json"))

    async def test_restartKillsTheOldForkAndLaunchesAFreshOne(self) -> None:
        provisioner = self.new_provisioner()
        old_pid = await self.launch(provisioner, "restart-old", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "restart-old.ready"))
        self.assertIsNone(await provisioner.poll())

        await provisioner.kill()
        await self.await_exit(provisioner)
        self.assertFalse(provisioner.has_process)

        new_pid = await self.launch(provisioner, "restart-new", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "restart-new.ready"))
        record = read_json(os.path.join(self.reports, "restart-new.json"))
        self.assertNotEqual(old_pid, new_pid)
        self.assertEqual(new_pid, record["pid"])
        self.assertIsNone(await provisioner.poll())

    async def test_deadKernelIsDetectedByPoll(self) -> None:
        provisioner = self.new_provisioner()
        pid = await self.launch(provisioner, "dead", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "dead.ready"))
        self.assertIsNone(await provisioner.poll())

        os.kill(pid, signal.SIGKILL)

        self.assertEqual(0, await self.await_exit(provisioner))
        self.assertFalse(provisioner.has_process)

    async def test_signallingADeadKernelIsIgnored(self) -> None:
        provisioner = self.new_provisioner()
        pid = await self.launch(provisioner, "dead-signal", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "dead-signal.ready"))
        os.kill(pid, signal.SIGKILL)
        deadline = time.monotonic() + 5.0
        while time.monotonic() < deadline and provisioner.process.poll() is None:
            await asyncio.sleep(0.02)
        self.assertEqual(0, provisioner.process.poll())

        provisioner.process.send_signal(signal.SIGINT)
        provisioner.process.terminate()
        provisioner.process.kill()

    async def await_exit(self, provisioner: Any, timeout: float = 5.0) -> int:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            await provisioner.wait()
            if not provisioner.has_process:
                return 0
            await asyncio.sleep(0.05)
        raise AssertionError("kernel did not exit within the timeout")

    async def test_venvSpecFallsBackToLocalProvisioner(self) -> None:
        provisioner = self.new_provisioner()
        cmd = [sys.executable, "-c", "import runpy; runpy.run_path('/x.py')", "-f", "/run/v.json"]

        await self.launch(provisioner, "venv", cmd=cmd)

        self.assertEqual(1, len(provisioner.fallback_calls))
        self.assertEqual(cmd, provisioner.fallback_calls[0][0])
        self.assertEqual({}, self.module._ZYGOTES)
        self.assertFalse(os.path.exists(os.path.join(self.reports, "venv.json")))

    async def test_otherKernelSpecFallsBackToLocalProvisioner(self) -> None:
        provisioner = self.new_provisioner()
        cmd = [sys.executable, "-m", "some_other_kernel", "-f", "/run/other.json"]

        await self.launch(provisioner, "other", cmd=cmd)

        self.assertEqual(1, len(provisioner.fallback_calls))
        self.assertEqual({}, self.module._ZYGOTES)

    async def test_userInstalledIpykernelFallsBackToLocalProvisioner(self) -> None:
        userbase = os.path.join(self.root.name, "pkgs-gnu")
        dist = os.path.join(userbase, "lib", "python3.12", "site-packages", "ipykernel-7.4.0.dist-info")
        os.makedirs(dist)
        provisioner = self.new_provisioner()

        await self.launch(provisioner, "user-ipykernel", extra_env={"PYTHONUSERBASE": userbase})

        self.assertEqual(1, len(provisioner.fallback_calls))
        self.assertEqual({}, self.module._ZYGOTES)
        self.assertFalse(os.path.exists(os.path.join(self.reports, "user-ipykernel.json")))

    async def test_zygoteStartupFailureFallsBackToLocalProvisioner(self) -> None:
        provisioner = self.new_provisioner()
        env = sandbox_env(self.modules, self.reports, "broken")
        env["PYTHONPATH"] = self.modules  # no shipped module -> `-m jupydroid_kernel_zygote` exits
        await provisioner.launch_kernel(
            self.cmd_for("broken"),
            env=env,
            cwd=self.root.name,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )

        self.assertEqual(1, len(provisioner.fallback_calls))
        self.assertEqual({}, self.module._ZYGOTES)

    async def test_deadZygoteIsReplacedOnTheNextLaunch(self) -> None:
        provisioner = self.new_provisioner()
        await self.launch(provisioner, "z1")
        read_json(os.path.join(self.reports, "z1.json"))
        handle = self.module._ZYGOTES[next(iter(self.module._ZYGOTES))]
        old_zygote_pid = handle.process.pid

        handle.stop()
        await self.launch(provisioner, "z2")
        record = read_json(os.path.join(self.reports, "z2.json"))
        new_handle = self.module._ZYGOTES[next(iter(self.module._ZYGOTES))]
        self.assertNotEqual(old_zygote_pid, new_handle.process.pid)
        self.assertEqual("imported", record["global_before"])

    async def test_concurrentLaunchesShareOneZygote(self) -> None:
        first = self.new_provisioner()
        second = self.new_provisioner()
        await asyncio.gather(
            self.launch(first, "concurrent-a"),
            self.launch(second, "concurrent-b"),
        )
        record_a = read_json(os.path.join(self.reports, "concurrent-a.json"))
        record_b = read_json(os.path.join(self.reports, "concurrent-b.json"))
        self.assertEqual(1, len(self.module._ZYGOTES))
        self.assertNotEqual(record_a["pid"], record_b["pid"])
        self.assertEqual(record_a["ppid"], record_b["ppid"])

    async def test_forkedKernelDoesNotKeepTheZygotePortOpen(self) -> None:
        provisioner = self.new_provisioner()
        await self.launch(provisioner, "port", extra_env={"ZYGOTE_TEST_SLEEP": "30"})
        wait_for_file(os.path.join(self.reports, "port.ready"))
        handle = self.module._ZYGOTES[next(iter(self.module._ZYGOTES))]
        stdin = handle.process.stdin
        if stdin is None:
            raise AssertionError("zygote has no stdin pipe")
        stdin.close()
        self.assertEqual(0, handle.process.wait(timeout=5.0))

        probe = __import__("socket").socket()
        probe.settimeout(1.0)
        try:
            refused = False
            try:
                probe.connect(("127.0.0.1", handle.port))
            except OSError:
                refused = True
            self.assertTrue(refused, "a listener is still open on the zygote's port")
        finally:
            probe.close()

    async def test_zygoteRefusesAWrongToken(self) -> None:
        provisioner = self.new_provisioner()
        await self.launch(provisioner, "token")
        read_json(os.path.join(self.reports, "token.json"))
        handle = self.module._ZYGOTES[next(iter(self.module._ZYGOTES))]

        reader, writer = await asyncio.open_connection("127.0.0.1", handle.port)
        writer.write(b'{"token":"wrong","argv":[],"cwd":"/","env":{}}\n')
        await writer.drain()
        line = await asyncio.wait_for(reader.readline(), timeout=5.0)
        writer.close()
        await writer.wait_closed()

        self.assertEqual({"error": "token"}, json.loads(line))
        self.assertTrue(handle.alive())

    async def test_zygoteExitsWhenItsStdinCloses(self) -> None:
        provisioner = self.new_provisioner()
        await self.launch(provisioner, "lifetime")
        read_json(os.path.join(self.reports, "lifetime.json"))
        handle = self.module._ZYGOTES[next(iter(self.module._ZYGOTES))]
        stdin = handle.process.stdin
        if stdin is None:
            raise AssertionError("zygote has no stdin pipe")

        stdin.close()

        self.assertEqual(0, handle.process.wait(timeout=5.0))
        self.assertFalse(handle.alive())

    async def test_kernelExitsWhenTheServerProcessDies(self) -> None:
        # A real server process owns the zygote stdin pipe; killing the server must take down both
        # the zygote and a forked kernel that is no longer its child after setsid.
        status_path = os.path.join(self.reports, "server-status.json")
        helper_env = os.environ.copy()
        helper_env.update(
            {
                "PYTHONPATH": os.pathsep.join(
                    [os.path.dirname(os.path.abspath(__file__)), helper_env.get("PYTHONPATH", "")]
                ),
                "PYTHONDONTWRITEBYTECODE": "1",
                "ZYGOTE_TEST_MODULES": self.modules,
                "ZYGOTE_TEST_REPORTS": self.reports,
                "ZYGOTE_TEST_CWD": self.root.name,
                "ZYGOTE_TEST_STATUS": status_path,
            }
        )
        helper = subprocess.Popen([sys.executable, "-c", _SERVER_HELPER], env=helper_env, cwd=self.root.name)

        def stop_helper() -> None:
            if helper.poll() is None:
                helper.kill()
            helper.wait(timeout=5.0)

        self.addCleanup(stop_helper)

        wait_for_file(status_path, timeout=30.0)
        status = read_json(status_path)
        self.addCleanup(self._kill_pid, status["child_pid"])
        self.addCleanup(self._kill_pid, status["zygote_pid"])
        wait_for_file(os.path.join(self.reports, "server-death.ready"), timeout=20.0)
        self.assertTrue(pid_alive(status["child_pid"]))
        self.assertTrue(pid_alive(status["zygote_pid"]))

        helper.kill()
        helper.wait(timeout=5.0)

        wait_until(lambda: not pid_alive(status["child_pid"]), timeout=10.0)
        wait_until(lambda: not pid_alive(status["zygote_pid"]), timeout=10.0)
        self.assertFalse(pid_alive(status["child_pid"]))
        self.assertFalse(pid_alive(status["zygote_pid"]))

    def _kill_pid(self, pid: int) -> None:
        try:
            os.kill(pid, signal.SIGKILL)
        except OSError:
            pass


if __name__ == "__main__":
    unittest.main()
