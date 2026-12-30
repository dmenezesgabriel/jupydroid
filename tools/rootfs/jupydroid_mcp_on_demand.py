"""On-demand start of the Space's MCP server.

`jupyter_server_mcp`'s start hook loads FastMCP, uvicorn and starlette and serves its port on every
Space start, even when no chat opens. That stack is ~47.8 MB of the server's idle PSS and ~1 % of a
core forever (ADR-0242). This gate starts it on the first consumer's request instead: one attempt at
a time, shared by concurrent callers, and retried after a failure.

The extension installs the trigger and port in the web app settings, where the ACP client's wait
(`jupydroid_mcp_ready.await_mcp_servers`) and the authenticated `/api/mcp/start` handler both find it.

Example:
    >>> gate = OnDemandStart(start=load, is_running=lambda: loaded)
    >>> await gate.ensure_started()
"""

from __future__ import annotations

import asyncio
from collections.abc import Awaitable, Callable, Mapping
from typing import cast

#: Web app settings key holding the sync trigger that requests a start and returns the pending attempt.
SETTINGS_REQUEST_START = "jupydroid_mcp_request_start"

#: Web app settings key holding the port this server's MCP extension will bind.
SETTINGS_PORT = "jupydroid_mcp_port"


def _consume_exception(task: asyncio.Future[None]) -> None:
    """Read a finished attempt's exception so fire-and-forget failures are not unretrieved warnings."""
    if task.cancelled():
        return
    task.exception()


class OnDemandStart:
    """One lazy start shared by every consumer; a failed attempt can be retried.

    Example:
        >>> gate = OnDemandStart(start=lambda: asyncio.sleep(0), is_running=lambda: False)
        >>> isinstance(gate.request(), asyncio.Future)
        True
    """

    def __init__(
        self,
        start: Callable[[], Awaitable[None]],
        is_running: Callable[[], bool],
    ) -> None:
        self._start = start
        self._is_running = is_running
        self._task: asyncio.Future[None] | None = None

    def request(self) -> asyncio.Future[None]:
        """Return the pending start, beginning it on the running loop when needed."""
        if self._is_running():
            if self._task is None or self._task.done():
                finished = asyncio.get_running_loop().create_future()
                finished.set_result(None)
                self._task = finished
            return self._task
        if self._task is None or self._task.done():
            attempt = asyncio.ensure_future(self._start())
            attempt.add_done_callback(_consume_exception)
            self._task = attempt
        return self._task

    async def ensure_started(self) -> None:
        """Wait for the single attempt without cancelling it when the calling request is cancelled.

        Example:
            >>> await gate.ensure_started()
        """
        await asyncio.shield(self.request())


def request_start_for_port(
    settings: Mapping[str, object],
    port: int,
) -> asyncio.Future[None] | None:
    """The pending on-demand start when `settings` belongs to an MCP server on `port`, else None.

    Example:
        >>> request_start_for_port({SETTINGS_PORT: 3001}, 3001) is None
        True
    """
    if settings.get(SETTINGS_PORT) != port:
        return None
    request_start = settings.get(SETTINGS_REQUEST_START)
    if not callable(request_start):
        return None
    pending = request_start()
    if not isinstance(pending, asyncio.Future):
        raise TypeError(f"{SETTINGS_REQUEST_START} returned {type(pending).__name__}, expected an asyncio.Future")
    return cast(asyncio.Future[None], pending)
