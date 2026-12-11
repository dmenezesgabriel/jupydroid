"""Runs jupyter_server_mcp's whole server preparation off the loop that answers requests.

`extension.py` imports `MCPServer` at module scope, and with it fastmcp, uvicorn and starlette:
3.90 s on the tablet (`Extension package jupyter_server_mcp took 3.9009s to import`, the server's
own log). Deferring that import into `start_extension` took it off the socket's bind, but the hook
runs on the loop that answers `api/status`
(`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`, `start_ioloop` schedules
`_post_start`, which awaits `ExtensionManager.start_all_extensions` in
`.../jupyter_server/extension/manager.py`), so the wait moved instead of leaving.

`asyncio.to_thread` runs the preparation - the import, `MCPServer`'s construction, its middleware
and its tools, which load `jupyter_ai_tools` through the entry point - on a worker thread; the await
yields the loop, which answers `api/status` while it runs. `stop_extension` keeps upstream's shape,
and nothing downstream of the preparation is touched. What is edited is jupyter-server-mcp 0.4.1's
`extension.py`; unchanged on https://github.com/jupyter-ai-contrib/jupyter-server-mcp at
d1823a5cdd1b.

A failure in the hook is logged by jupyter_server's `ExtensionManager.start_extension` and leaves the
server serving with no tools, as a failure in `MCPServer(...)` already did. The import has to stay
inside the function that runs on the thread, so the module scope still carries none of it.

Each edit must match exactly once, so a release that changes the file fails the image build here,
which is the moment to check whether upstream has made the cut and this can go.
"""

import importlib.util
import pathlib
import sys

MODULE_SCOPE_IMPORT = "\nfrom .mcp_server import MCPServer\n"
FUNCTION_START = (
    "    async def start_extension(self):\n"
    '        """Start the extension - called after Jupyter Server starts."""\n'
    "        try:\n"
)
PREPARATION = (
    "            self.mcp_server_instance = MCPServer(\n"
    "                parent=self, name=self.mcp_name, port=self.mcp_port\n"
    "            )\n"
    "\n"
    "            # Add middleware from entrypoints, then from configuration\n"
    "            self._add_middleware(\n"
    '                self._discover_entrypoint_middleware(), source="entrypoints"\n'
    "            )\n"
    '            self._add_middleware(self.mcp_middleware, source="configuration")\n'
    "\n"
    "            # Register tools from entrypoints, then from configuration\n"
    "            entrypoint_tools = self._discover_entrypoint_tools()\n"
    '            self._register_tools(entrypoint_tools, source="entrypoints")\n'
    '            self._register_tools(self.mcp_tools, source="configuration")\n'
)
PREPARATION_ON_THREAD = "            await asyncio.to_thread(self._prepare_mcp_server)\n"
PREPARER = (
    "    def _prepare_mcp_server(self):\n"
    '        """Build the MCP server and register its tools: their imports are the slow part."""\n'
    "        from .mcp_server import MCPServer\n"
    "\n"
    "        self.mcp_server_instance = MCPServer(\n"
    "            parent=self, name=self.mcp_name, port=self.mcp_port\n"
    "        )\n"
    "\n"
    "        # Add middleware from entrypoints, then from configuration\n"
    "        self._add_middleware(\n"
    '            self._discover_entrypoint_middleware(), source="entrypoints"\n'
    "        )\n"
    '        self._add_middleware(self.mcp_middleware, source="configuration")\n'
    "\n"
    "        # Register tools from entrypoints, then from configuration\n"
    "        entrypoint_tools = self._discover_entrypoint_tools()\n"
    '        self._register_tools(entrypoint_tools, source="entrypoints")\n'
    '        self._register_tools(self.mcp_tools, source="configuration")\n'
    "\n"
)


def extension_path() -> pathlib.Path:
    found = importlib.util.find_spec("jupyter_server_mcp")
    if found is None or found.origin is None:
        sys.exit(f"jupyter_server_mcp has no file origin, expected an installed package: {found!r}")
    return pathlib.Path(found.origin).with_name("extension.py")


def replace_once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    if count != 1:
        sys.exit(f"extension.py holds {count} copies of {old!r}, expected exactly 1")
    return source.replace(old, new)


path = extension_path()
source = replace_once(path.read_text(), MODULE_SCOPE_IMPORT, "\n")
source = replace_once(source, FUNCTION_START, PREPARER + FUNCTION_START)
path.write_text(replace_once(source, PREPARATION, PREPARATION_ON_THREAD))
print(f"moved MCPServer's import, construction and tools onto a thread in {path}")
