#!/usr/bin/env python3
"""The shipped kernel zygote's protocol and process lifetime, run as a real subprocess."""

from __future__ import annotations

import asyncio
import json
import os
import subprocess
import sys
import unittest

from zygote_support import (
    DEFAULT_ARGV,
    load_provisioner_module,
    make_sandbox,
    sandbox_env,
    stop_all,
)


class ZygoteProcessTest(unittest.IsolatedAsyncioTestCase):
    async def test_tokenIsRequiredAndParentPipeKeepsItAlive(self) -> None:
        root, modules, reports = make_sandbox()
        self.addCleanup(root.cleanup)
        provisioner_module = load_provisioner_module()
        self.addCleanup(stop_all, provisioner_module)
        cmd = list(DEFAULT_ARGV)
        cmd[0] = sys.executable
        provisioner = provisioner_module.JupydroidZygoteProvisioner()
        await provisioner.launch_kernel(
            cmd,
            env=sandbox_env(modules, reports, "direct"),
            cwd=root.name,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        self.addCleanup(lambda: self._kill_if_alive(provisioner.pid))
        handle = provisioner_module._ZYGOTES[next(iter(provisioner_module._ZYGOTES))]

        answer = await self._request(handle.port, {"token": "wrong"})
        self.assertEqual({"error": "token"}, answer)
        self.assertTrue(handle.alive())

        answer = await self._request(handle.port, "not a mapping")
        self.assertIn("error", answer)

        stdin = handle.process.stdin
        if stdin is None:
            raise AssertionError("zygote has no stdin pipe")
        stdin.close()
        self.assertEqual(0, handle.process.wait(timeout=5.0))

    async def test_malformedRequestDoesNotKillTheZygote(self) -> None:
        root, modules, reports = make_sandbox()
        self.addCleanup(root.cleanup)
        provisioner_module = load_provisioner_module()
        self.addCleanup(stop_all, provisioner_module)
        cmd = list(DEFAULT_ARGV)
        cmd[0] = sys.executable
        provisioner = provisioner_module.JupydroidZygoteProvisioner()
        await provisioner.launch_kernel(
            cmd,
            env=sandbox_env(modules, reports, "malformed"),
            cwd=root.name,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
        )
        self.addCleanup(lambda: self._kill_if_alive(provisioner.pid))
        handle = provisioner_module._ZYGOTES[next(iter(provisioner_module._ZYGOTES))]

        reader, writer = await asyncio.open_connection("127.0.0.1", handle.port)
        writer.write(b"this is not json\n")
        await writer.drain()
        line = await asyncio.wait_for(reader.readline(), timeout=5.0)
        writer.close()
        await writer.wait_closed()

        self.assertIn("error", json.loads(line))
        self.assertTrue(handle.alive())

    async def _request(self, port: int, payload: object) -> dict:
        reader, writer = await asyncio.open_connection("127.0.0.1", port)
        writer.write((json.dumps(payload) + "\n").encode())
        await writer.drain()
        line = await asyncio.wait_for(reader.readline(), timeout=5.0)
        writer.close()
        await writer.wait_closed()
        return dict(json.loads(line))

    def _kill_if_alive(self, pid: int) -> None:
        try:
            os.kill(pid, 9)
        except OSError:
            pass


if __name__ == "__main__":
    unittest.main()
