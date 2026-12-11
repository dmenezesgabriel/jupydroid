"""Proves an agent is handed a loopback MCP server only after its port accepts.

Run at image build time, after the strip, so the bytecode tested is the bytecode shipped. A Space's
server answers `api/status` before `jupyter_server_mcp` has finished loading: on SM-X216B its MCP
port bound 6.7 to 9.75 s after the first answered status (the server's own log), so a chat whose
session is created in that window would hand its agent a URL nothing listened on. opencode 1.19.3
connects every server inside `session/new` and keeps no client for one that refused
(`sst/opencode@v1.19.3` `packages/opencode/src/acp/service.ts` `registerMcpServers`,
`packages/opencode/src/mcp/index.ts` `create`/`tools`), which silently costs that session
`insert_cell`. `jupydroid_mcp_ready` is the bounded wait `default_acp_client.py` now calls before
`session/new` and `session/load`; this probe holds each half of that:

- a loopback port that is closed now and bound 0.4 s later is waited for, and the wait returns only
  once the port accepts;
- a non-loopback URL is passed over at once, because a remote server is not this device's to wait
  for;
- a loopback port that never binds ends the wait at its timeout instead of raising, so a broken tool
  costs one wait, not the chat;
- the shipped `JaiAcpClient.create_session` calls that wait before it proposes the servers, and
  `_load_session_rpc` does the same before `session/load`.

`docs/adr/0225-*` records the measurement and the decision.
"""

import asyncio
import inspect
import socket
import types
from typing import Any, cast

from jupyter_ai_acp_client.default_acp_client import JaiAcpClient

import jupydroid_mcp_ready as ready


class Server:
    """The shape the ACP client builds: an HTTP MCP server is anything carrying a `url`."""

    def __init__(self, url: str) -> None:
        self.url = url


class Persona:
    """Everything `create_session` reads off a persona."""

    def get_chat_dir(self) -> str:
        return "/"


class FakeConnection:
    """What `create_session` reaches through `get_connection`, with no agent behind it."""

    def __init__(self) -> None:
        self.proposed: list[list[object]] = []

    async def new_session(self, cwd: str, mcp_servers: list[object]) -> object:
        self.proposed.append(list(mcp_servers))
        return types.SimpleNamespace(session_id="probe-session")


def client_over(connection: FakeConnection, servers: list[object]) -> JaiAcpClient:
    """A real `JaiAcpClient` whose agent and persona reads are the two fakes above."""

    client = JaiAcpClient.__new__(JaiAcpClient)
    client._personas_by_session = {}

    async def get_connection() -> FakeConnection:
        return connection

    async def get_mcp_servers(_persona: object) -> list[object]:
        return servers

    object.__setattr__(client, "get_connection", get_connection)
    object.__setattr__(client, "_get_mcp_servers", get_mcp_servers)
    return client


def free_port() -> int:
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return int(probe.getsockname()[1])


async def delayed_listener(port: int, delay: float) -> asyncio.Server:
    """A listener that starts accepting only after `delay`, the way a loading extension binds."""
    await asyncio.sleep(delay)
    return await asyncio.start_server(lambda _reader, writer: writer.close(), "127.0.0.1", port)


async def case_delayed_bind() -> None:
    port = free_port()
    bind = asyncio.create_task(delayed_listener(port, 0.4))
    loop = asyncio.get_running_loop()
    begin = loop.time()
    await ready.await_mcp_servers([Server(f"http://127.0.0.1:{port}/mcp")], timeout=5.0, poll=0.02)
    waited = loop.time() - begin
    listener = await bind
    listener.close()
    await listener.wait_closed()
    assert waited >= 0.3, f"the wait returned in {waited:.3f} s, before the port bound at 0.4 s"


async def case_remote_skipped() -> None:
    loop = asyncio.get_running_loop()
    begin = loop.time()
    await ready.await_mcp_servers([Server("https://192.0.2.1/mcp")], timeout=5.0)
    elapsed = loop.time() - begin
    assert elapsed < 0.2, f"a non-loopback server was waited on for {elapsed:.3f} s, expected no wait"


async def case_timeout_is_bounded() -> None:
    port = free_port()
    loop = asyncio.get_running_loop()
    begin = loop.time()
    await ready.await_mcp_servers([Server(f"http://127.0.0.1:{port}/mcp")], timeout=0.3, poll=0.02)
    elapsed = loop.time() - begin
    assert 0.2 <= elapsed < 2.0, f"the wait over a dead port returned in {elapsed:.3f} s, expected ~0.3 s"


async def case_create_session_waits() -> None:
    """The client's own `create_session` does not propose the servers before the port accepts."""
    port = free_port()
    bind = asyncio.create_task(delayed_listener(port, 0.4))
    connection = FakeConnection()
    client = client_over(connection, [Server(f"http://127.0.0.1:{port}/mcp")])
    loop = asyncio.get_running_loop()
    begin = loop.time()
    await client.create_session(cast(Any, Persona()))
    waited = loop.time() - begin
    listener = await bind
    listener.close()
    await listener.wait_closed()
    assert waited >= 0.3, f"create_session returned in {waited:.3f} s, before the port bound at 0.4 s"
    assert len(connection.proposed) == 1, f"new_session ran {len(connection.proposed)} times, expected once"


def case_load_session_calls_wait() -> None:
    load = inspect.getsource(JaiAcpClient._load_session_rpc)
    wait = "await_mcp_servers(mcp_servers)"
    assert wait in load, f"_load_session_rpc does not call {wait}: {load}"
    assert load.index(wait) < load.index("conn.load_session("), (
        "_load_session_rpc hands the servers over before waiting"
    )


def case_endpoint_shape() -> None:
    assert ready.loopback_endpoint(Server("http://127.0.0.1:3001/mcp")) == ("127.0.0.1", 3001)
    assert ready.loopback_endpoint(Server("http://localhost:3001/mcp")) == ("localhost", 3001)
    assert ready.loopback_endpoint(Server("https://mcp.example.com/mcp")) is None
    assert ready.loopback_endpoint(object()) is None


async def main() -> None:
    case_endpoint_shape()
    await case_delayed_bind()
    await case_remote_skipped()
    await case_timeout_is_bounded()
    await case_create_session_waits()
    case_load_session_calls_wait()
    print("a loopback MCP server is waited for before the agent is handed it")


if __name__ == "__main__":
    asyncio.run(main())
