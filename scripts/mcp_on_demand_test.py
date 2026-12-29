"""Unit tests for the on-demand MCP start gate and the ACP client's trigger.

The shipped modules live under tools/rootfs/ and run under the image's Python 3.12; these tests read
them from the checkout as plain modules (no image imports on this path).
"""

from __future__ import annotations

import asyncio
import importlib.util
import socket
import sys
import unittest
from pathlib import Path
from types import ModuleType
from unittest import mock

ROOT = Path(__file__).resolve().parent.parent
ROOTFS = ROOT / "tools" / "rootfs"
if str(ROOTFS) not in sys.path:
    sys.path.insert(0, str(ROOTFS))

import jupydroid_mcp_on_demand as on_demand  # noqa: E402
import jupydroid_mcp_ready as ready  # noqa: E402


def load_patch_module() -> ModuleType:
    """The build-time patch script, loaded without running its `main`."""
    spec = importlib.util.spec_from_file_location("mcp_on_demand_patch", ROOTFS / "mcp_on_demand_patch.py")
    if spec is None or spec.loader is None:
        raise RuntimeError(f"could not load {ROOTFS / 'mcp_on_demand_patch.py'}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return int(probe.getsockname()[1])


class Server:
    def __init__(self, url: str) -> None:
        self.url = url


class OnDemandStartTest(unittest.TestCase):
    def test_concurrent_callers_shareOneAttempt(self) -> None:
        started = asyncio.Event()
        release = asyncio.Event()
        calls = 0

        async def start() -> None:
            nonlocal calls
            calls += 1
            started.set()
            await release.wait()

        async def run() -> None:
            gate = on_demand.OnDemandStart(start=start, is_running=lambda: False)
            first = asyncio.create_task(gate.ensure_started())
            await started.wait()
            second = asyncio.create_task(gate.ensure_started())
            await asyncio.sleep(0)
            self.assertEqual(1, calls)
            self.assertFalse(second.done())
            release.set()
            await asyncio.gather(first, second)

        asyncio.run(run())
        self.assertEqual(1, calls)

    def test_request_startsImmediatelyWithoutAwaiting(self) -> None:
        calls = 0

        async def start() -> None:
            nonlocal calls
            calls += 1

        async def run() -> None:
            gate = on_demand.OnDemandStart(start=start, is_running=lambda: False)
            pending = gate.request()
            self.assertIsInstance(pending, asyncio.Future)
            await pending
            self.assertEqual(1, calls)

        asyncio.run(run())

    def test_aFailedAttemptCanBeRetried(self) -> None:
        calls = 0

        async def start() -> None:
            nonlocal calls
            calls += 1
            if calls == 1:
                raise RuntimeError("first load failed")

        async def run() -> None:
            gate = on_demand.OnDemandStart(start=start, is_running=lambda: False)
            with self.assertRaisesRegex(RuntimeError, "first load failed"):
                await gate.ensure_started()
            await gate.ensure_started()
            self.assertEqual(2, calls)

        asyncio.run(run())

    def test_aRunningServerSkipsStart(self) -> None:
        calls = 0

        async def start() -> None:
            nonlocal calls
            calls += 1

        async def run() -> None:
            gate = on_demand.OnDemandStart(start=start, is_running=lambda: True)
            await gate.ensure_started()
            self.assertEqual(0, calls)

        asyncio.run(run())

    def test_cancellingAWaitingCallerKeepsTheAttempt(self) -> None:
        started = asyncio.Event()
        release = asyncio.Event()
        finished = False

        async def start() -> None:
            nonlocal finished
            started.set()
            await release.wait()
            finished = True

        async def run() -> None:
            gate = on_demand.OnDemandStart(start=start, is_running=lambda: False)
            waiting = asyncio.create_task(gate.ensure_started())
            await started.wait()
            waiting.cancel()
            with self.assertRaises(asyncio.CancelledError):
                await waiting
            release.set()
            await gate.ensure_started()
            self.assertTrue(finished)

        asyncio.run(run())


class RequestStartForPortTest(unittest.TestCase):
    def test_aMatchingPortRequestsTheStart(self) -> None:
        called = 0

        async def run() -> None:
            def trigger() -> asyncio.Future[None]:
                nonlocal called
                called += 1
                future: asyncio.Future[None] = asyncio.get_running_loop().create_future()
                future.set_result(None)
                return future

            settings: dict[str, object] = {
                on_demand.SETTINGS_PORT: 3001,
                on_demand.SETTINGS_REQUEST_START: trigger,
            }
            pending = on_demand.request_start_for_port(settings, 3001)
            if pending is None:
                self.fail("a matching port with a trigger returned no pending start")
            await pending
            self.assertEqual(1, called)

        asyncio.run(run())

    def test_anotherPortOrMissingTriggerDoesNotStart(self) -> None:
        called = 0

        def trigger() -> None:
            nonlocal called
            called += 1

        settings: dict[str, object] = {
            on_demand.SETTINGS_PORT: 3001,
            on_demand.SETTINGS_REQUEST_START: trigger,
        }
        self.assertIsNone(on_demand.request_start_for_port(settings, 4000))
        self.assertIsNone(on_demand.request_start_for_port({}, 3001))
        self.assertEqual(0, called)

    def test_aNonFutureReturnIsATypeErrorNamingTheExpectedShape(self) -> None:
        settings: dict[str, object] = {
            on_demand.SETTINGS_PORT: 3001,
            on_demand.SETTINGS_REQUEST_START: lambda: object(),
        }
        with self.assertRaisesRegex(TypeError, "expected an asyncio.Future"):
            on_demand.request_start_for_port(settings, 3001)


class ReadyTriggersOnDemandTest(unittest.TestCase):
    def test_awaitMcpServersRequestsTheMatchingServersStartBeforeWaiting(self) -> None:
        async def run() -> None:
            port = free_port()
            listeners: list[asyncio.Server] = []
            triggered = False

            async def request_start() -> None:
                nonlocal triggered
                triggered = True
                await asyncio.sleep(0.2)
                listeners.append(await asyncio.start_server(lambda _reader, writer: writer.close(), "127.0.0.1", port))

            settings: dict[str, object] = {
                on_demand.SETTINGS_PORT: port,
                on_demand.SETTINGS_REQUEST_START: lambda: asyncio.ensure_future(request_start()),
            }
            loop = asyncio.get_running_loop()
            begin = loop.time()
            with mock.patch.object(ready, "running_server_settings", return_value=settings):
                await ready.await_mcp_servers([Server(f"http://127.0.0.1:{port}/mcp")], timeout=5.0, poll=0.02)
            elapsed = loop.time() - begin
            for listener in listeners:
                listener.close()
                await listener.wait_closed()
            self.assertTrue(triggered)
            self.assertGreaterEqual(elapsed, 0.18)

        asyncio.run(run())

    def test_anotherPortsServerIsNotTriggered(self) -> None:
        async def run() -> None:
            port = free_port()
            triggered = False

            def trigger() -> asyncio.Future[None]:
                nonlocal triggered
                triggered = True
                future: asyncio.Future[None] = asyncio.get_running_loop().create_future()
                future.set_result(None)
                return future

            settings: dict[str, object] = {
                on_demand.SETTINGS_PORT: 9999,
                on_demand.SETTINGS_REQUEST_START: trigger,
            }
            with mock.patch.object(ready, "running_server_settings", return_value=settings):
                await ready.await_mcp_servers([Server(f"http://127.0.0.1:{port}/mcp")], timeout=0.05, poll=0.01)
            self.assertFalse(triggered)

        asyncio.run(run())

    def test_aFailingTriggerDoesNotFailTheChatsWait(self) -> None:
        async def run() -> None:
            port = free_port()

            async def failing() -> None:
                raise RuntimeError("load failed")

            settings: dict[str, object] = {
                on_demand.SETTINGS_PORT: port,
                on_demand.SETTINGS_REQUEST_START: lambda: asyncio.ensure_future(failing()),
            }
            with mock.patch.object(ready, "running_server_settings", return_value=settings):
                await ready.await_mcp_servers([Server(f"http://127.0.0.1:{port}/mcp")], timeout=0.05, poll=0.01)

        asyncio.run(run())


class PatchAnchorsTest(unittest.TestCase):
    """The patch refuses a source whose anchor it no longer recognises."""

    def test_patchRefusesASourceWithoutTheAnchor(self) -> None:
        patch_module = load_patch_module()
        with self.assertRaises(SystemExit) as raised:
            patch_module.patch("class MCPExtensionApp:\n    pass\n")
        self.assertIn("expected exactly 1", str(raised.exception))


if __name__ == "__main__":
    unittest.main()
