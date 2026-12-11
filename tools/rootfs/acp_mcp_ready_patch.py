"""Waits for a loopback MCP server before `jupyter_ai_acp_client` hands it to an agent.

`default_acp_client.py` builds the agent's MCP server list and passes it to `session/new` and
`session/load` unchanged. The server it names may still be loading: `jupyter_server` answers
`api/status` before `jupyter_server_mcp`'s start hook has bound its port (on SM-X216B the port bound
9.75 s after the first answer), and opencode 1.19.3 connects every server inside `session/new` and
keeps no client for one that refused (`sst/opencode@v1.19.3`
`packages/opencode/src/acp/service.ts` `registerMcpServers`, `.../mcp/index.ts` `create` and
`tools`), silently costing that session `insert_cell`.

`jupydroid_mcp_ready.await_mcp_servers` is the wait: loopback HTTP servers only, bounded, and a
timeout logs and hands the server over rather than failing the chat. This patch puts it at the one
place that consumes the list, so every harness's new and reloaded sessions wait, and no UI has to
hold the whole Chat back. What is edited is jupyter-ai-acp-client 0.3.3's `default_acp_client.py`;
unchanged upstream at https://github.com/jupyter-ai/jupyter-ai-acp-client (the version pinned in
requirements.lock).

Each anchor must match exactly once, so a release that changes the file fails the image build here,
which is the moment to check whether upstream has made the wait and this can go.
"""

import importlib.util
import pathlib
import sys

IMPORT_ANCHOR = "from time import time\n"
IMPORT_ADDITION = "from time import time\n\nfrom jupydroid_mcp_ready import await_mcp_servers\n"

WAIT = "        await await_mcp_servers(mcp_servers)\n"
CREATE_ANCHOR = (
    "        conn = await self.get_connection()\n"
    "        mcp_servers = await self._get_mcp_servers(persona)\n"
    "        session = await conn.new_session(cwd=persona.get_chat_dir(), mcp_servers=mcp_servers)\n"
)
CREATE_PATCHED = (
    "        conn = await self.get_connection()\n"
    "        mcp_servers = await self._get_mcp_servers(persona)\n"
    f"{WAIT}"
    "        session = await conn.new_session(cwd=persona.get_chat_dir(), mcp_servers=mcp_servers)\n"
)
LOAD_ANCHOR = (
    "        conn = await self.get_connection()\n"
    "        mcp_servers = await self._get_mcp_servers(persona)\n"
    "        self._replayed_updates.begin(session_id)\n"
)
LOAD_PATCHED = (
    "        conn = await self.get_connection()\n"
    "        mcp_servers = await self._get_mcp_servers(persona)\n"
    f"{WAIT}"
    "        self._replayed_updates.begin(session_id)\n"
)


def client_path() -> pathlib.Path:
    found = importlib.util.find_spec("jupyter_ai_acp_client")
    if found is None or found.origin is None:
        sys.exit(f"jupyter_ai_acp_client has no file origin, expected an installed package: {found!r}")
    return pathlib.Path(found.origin).with_name("default_acp_client.py")


def replace_once(text: str, anchor: str, replacement: str, path: pathlib.Path) -> str:
    count = text.count(anchor)
    if count != 1:
        sys.exit(f"{path} holds {count} copies of the anchor {anchor!r}, expected exactly one")
    return text.replace(anchor, replacement)


def main() -> None:
    path = client_path()
    text = path.read_text(encoding="utf-8")
    text = replace_once(text, IMPORT_ANCHOR, IMPORT_ADDITION, path)
    text = replace_once(text, CREATE_ANCHOR, CREATE_PATCHED, path)
    text = replace_once(text, LOAD_ANCHOR, LOAD_PATCHED, path)
    path.write_text(text, encoding="utf-8")
    print(f"{path}: the agent is handed a loopback MCP server only after it accepts")


if __name__ == "__main__":
    main()
