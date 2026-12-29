"""Waits for a loopback HTTP MCP server to accept before an agent is handed it.

`jupyter_ai_acp_client` builds an agent's MCP server list when a chat's first message creates its
ACP session (`jupyter_ai_acp_client/default_acp_client.py`, `create_session` and
`_load_session_rpc`). The client runs in the server process, and the server answers `api/status`
before its extensions have finished starting: on SM-X216B the MCP port bound 9.75 s after the
first answered status (the server's own log, `Starting MCP server … with transport` and
`✅ MCP server started on port`). opencode 1.19.3 connects every server inside `session/new` and
keeps no client for one that refused (`sst/opencode@v1.19.3`
`packages/opencode/src/acp/service.ts` `registerMcpServers`, `packages/opencode/src/mcp/index.ts`
`create` and `tools`), so the session that asked first silently lost `insert_cell` for its life.

A loopback server is one this device runs, and the port accepts only after `jupyter_server_mcp` has
loaded its stack, constructed the server and registered its tools (`usr/lib/python3.12/
site-packages/jupyter_server_mcp/extension.py`, `_prepare_mcp_server` then `start_server`), so an
accepted connection is the signal the agent needs. The extension now loads on first demand
(ADR-0242), so when the loopback endpoint is this server's own MCP port, the wait requests that
start before polling. A remote server is not ours to wait for and is passed over. A loopback server
that never binds costs one bounded wait and is handed over anyway, so a broken tool does not hold
the chat forever.

    await await_mcp_servers(mcp_servers, timeout=20.0)
"""

import asyncio
import logging
from collections.abc import Iterable, Mapping
from typing import cast
from urllib.parse import urlsplit

import jupydroid_mcp_on_demand as on_demand

log = logging.getLogger(__name__)

DEFAULT_TIMEOUT_SECONDS = 20.0
DEFAULT_POLL_SECONDS = 0.1
LOOPBACK_HOSTS = frozenset({"127.0.0.1", "localhost", "::1"})


def loopback_endpoint(server: object) -> tuple[str, int] | None:
    """The `(host, port)` a loopback HTTP MCP server is reached at; None for anything else.

    >>> loopback_endpoint(type("Server", (), {"url": "http://127.0.0.1:3001/mcp"})())
    ('127.0.0.1', 3001)
    """
    url = getattr(server, "url", None)
    if not isinstance(url, str):
        return None
    parts = urlsplit(url)
    if parts.hostname not in LOOPBACK_HOSTS:
        return None
    try:
        port = parts.port
    except ValueError:
        return None
    return parts.hostname, port or (443 if parts.scheme == "https" else 80)


async def port_accepts(host: str, port: int) -> bool:
    """One TCP connection to `host:port`; any refusal is "not yet", never an error."""
    try:
        _, writer = await asyncio.open_connection(host, port)
    except OSError:
        return False
    writer.close()
    await writer.wait_closed()
    return True


async def await_endpoint(host: str, port: int, timeout: float, poll: float) -> bool:
    """Polls until the port accepts, bounded by `timeout`; True if it accepted in time."""
    loop = asyncio.get_running_loop()
    deadline = loop.time() + timeout
    while True:
        if await port_accepts(host, port):
            return True
        remaining = deadline - loop.time()
        if remaining <= 0:
            return False
        await asyncio.sleep(min(poll, remaining))


def running_server_settings() -> Mapping[str, object]:
    """The running jupyter_server's web-app settings, or an empty mapping outside one.

    Example:
        >>> isinstance(running_server_settings(), Mapping)
        True
    """
    try:
        from jupyter_server.serverapp import ServerApp
    except ImportError:
        return {}
    app = ServerApp.instance()
    web_app = getattr(app, "web_app", None)
    settings = getattr(web_app, "settings", None)
    if not isinstance(settings, Mapping):
        return {}
    return cast(Mapping[str, object], settings)


async def trigger_on_demand(host: str, port: int) -> None:
    """Request this server's MCP extension to start when [port] is its configured MCP port."""
    pending = on_demand.request_start_for_port(running_server_settings(), port)
    if pending is None:
        return
    try:
        await pending
    except Exception as failure:  # noqa: BLE001 - the bounded wait below still decides the outcome
        log.warning("on-demand MCP start on %s:%d failed: %r", host, port, failure)


async def await_mcp_servers(
    servers: Iterable[object],
    timeout: float = DEFAULT_TIMEOUT_SECONDS,
    poll: float = DEFAULT_POLL_SECONDS,
) -> None:
    """Waits for every loopback HTTP server in `servers`; leaves the rest untouched.

    Example:
        >>> asyncio.run(await_mcp_servers([], timeout=0.0))
    """
    for server in servers:
        endpoint = loopback_endpoint(server)
        if endpoint is None:
            continue
        await trigger_on_demand(*endpoint)
        if await await_endpoint(*endpoint, timeout, poll):
            continue
        log.warning(
            "loopback MCP server %s:%d did not accept within %.1f s; handing it over anyway",
            endpoint[0],
            endpoint[1],
            timeout,
        )
