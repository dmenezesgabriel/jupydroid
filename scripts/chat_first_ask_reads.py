#!/usr/bin/env python3
"""Where a chat's first ask sat relative to the MCP port's bind, read after a Chat flow.

`scripts/chat-first-ask-driver.sh` sends the first message of a new chat while base's server has
just answered `api/status` and `jupyter_server_mcp` may still be loading. The screen cannot say
whether that ask really arrived inside the window, so this reads the server's own log and the
chat's stored messages:

- the last `✅ MCP server started on port` line is the moment the MCP port bound;
- the last `ACP client session for` line is the moment the agent was handed its MCP server list
  and the session was created (jupyter_ai_acp_client logs it after `session/new` returns);
- the first user message in the `.chat` file is the ask, stamped in epoch seconds.

The two properties are the point of the flow: the session must have been created **after** the bind,
so the ACP client waited instead of handing the agent a port nothing listened on
(`jupydroid_mcp_ready.await_mcp_servers`), and the ask's own position is reported. It is reported
rather than required because the app's path to a session - the chat's socket, the personas, the
agent's own startup - is longer than the MCP load on this tablet, so an ask after the bind is the
measured normal; a session before it is the defect.

    python3 scripts/chat_first_ask_reads.py <the flow's server log> <the flow's .chat>
"""

import json
import re
import sys
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

TypedMessage = dict[str, Any]

LOG_STAMP = re.compile(r"^\[[A-Z] (\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d+) ")
BIND = "✅ MCP server started on port "
SESSION = "ACP client session for "
PERSONA_PREFIX = "jupyter-ai-personas::"
HIDDEN_PREFIX = "hidden::"


class FirstAskReadError(Exception):
    """The run did not exercise the window, or the client did not wait for it."""


def stamp_seconds(line: str) -> float:
    """The epoch second a `jupyter_server` log line was written, which the server records in UTC.

    >>> stamp_seconds("[I 2026-12-11 05:27:39.428 MCPExtensionApp] ✅ MCP server started on port 1")
    1796966859.428
    """
    found = LOG_STAMP.match(line)
    if found is None:
        raise FirstAskReadError(f"a log line carries no timestamp: {line!r}")
    written = datetime.strptime(found.group(1), "%Y-%m-%d %H:%M:%S.%f").replace(tzinfo=UTC)
    return written.timestamp()


def last_marker_seconds(log_path: str, marker: str) -> float:
    """When the last line holding `marker` was written; a log without one is the defect itself."""
    lines = Path(log_path).read_text(encoding="utf-8", errors="replace").splitlines()
    marked = [line for line in lines if marker in line]
    if not marked:
        raise FirstAskReadError(f"{log_path} carries no {marker!r}, so the step it records never ran")
    return stamp_seconds(marked[-1])


def first_ask_seconds(messages: list[TypedMessage]) -> float:
    """The first user message's stamp; a chat with no user message never asked anything.

    >>> first_ask_seconds([{"sender": "me", "body": "hi", "time": 7.5}])
    7.5
    """
    for message in messages:
        sender = str(message.get("sender", ""))
        if sender.startswith(PERSONA_PREFIX) or sender.startswith(HIDDEN_PREFIX):
            continue
        if str(message.get("body", "")).strip():
            return float(message["time"])
    raise FirstAskReadError(f"the chat holds no user message: {[m.get('body') for m in messages]}")


def require_session_after_bind(ask: float, bind: float, session: float) -> str:
    """Fails only when the session was created before the port bound: the agent got a dead URL.

    The ask's own position is reported, not required: the app's path to a chat's session takes
    longer than the MCP load on this tablet, so an ask after the bind is the measured normal.

    >>> require_session_after_bind(3.0, 2.0, 9.0)
    'the ask arrived 1.000 s after the MCP port bound, and the session was created 7.000 s after it'
    """
    if session <= bind:
        raise FirstAskReadError(
            f"the ACP session was created {bind - session:.3f} s before the MCP port bound, so the "
            f"agent was handed a server that was not listening",
        )
    return (
        f"the ask arrived {ask - bind:+.3f} s from the MCP port's bind (ahead of it when negative), "
        f"and the session was created {session - bind:.3f} s after it"
    )


def read_messages(path: str) -> list[TypedMessage]:
    with open(path, encoding="utf-8") as chat:
        messages: list[TypedMessage] = json.load(chat)["messages"]
    return messages


def main(argv: list[str]) -> int:
    log_path, chat_path = argv[0], argv[1]
    ask = first_ask_seconds(read_messages(chat_path))
    bind = last_marker_seconds(log_path, BIND)
    session = last_marker_seconds(log_path, SESSION)
    print(f"{chat_path}: {require_session_after_bind(ask, bind, session)}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except FirstAskReadError as error:
        print(f"{sys.argv[0]}: {error}", file=sys.stderr)
        sys.exit(1)
