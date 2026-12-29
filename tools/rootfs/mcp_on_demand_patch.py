"""Leaves jupyter_server_mcp's stack unloaded at server start and starts it on first demand.

The extension's start hook imports FastMCP, uvicorn and starlette, builds the MCP server and serves
its port on every Space start, even when no chat opens. That costs ~47.8 MB of the server's idle PSS,
~1 % of a core forever and ~2.3 s CPU per start (ADR-0242). This patch keeps the extension package,
its traits and an authenticated start route loaded, but `start_extension` only logs; a consumer calls
the installed `OnDemandStart` trigger (through `POST /api/mcp/start` or
`jupydroid_mcp_ready.await_mcp_servers`) and the same preparation runs off the loop on a worker thread.

What is edited is jupyter-server-mcp 0.4.1's `extension.py`; unchanged on
https://github.com/jupyter-ai-contrib/jupyter-server-mcp at d1823a5cdd1b. Each edit must match exactly
once, so a release that changes the file fails the image build here, which is the moment to check
whether upstream added an on-demand start that this can go.
"""

import importlib.util
import pathlib
import sys

MODULE_SCOPE_IMPORT = "\nfrom .mcp_server import MCPServer\n"

RUNTIME_IMPORT_ANCHOR = (
    "from .runtime import info_file_path, remove_info_file, write_info_file\n\nlogger = logging.getLogger(__name__)\n"
)
TRIGGER_IMPORTS_AND_HANDLER = (
    "from .runtime import info_file_path, remove_info_file, write_info_file\n\n"
    "import tornado.web\n"
    "from jupyter_server.base.handlers import APIHandler\n"
    "\n"
    "from jupydroid_mcp_on_demand import OnDemandStart, SETTINGS_PORT, SETTINGS_REQUEST_START\n"
    "\n"
    "logger = logging.getLogger(__name__)\n"
    "\n"
    "\n"
    "class McpStartHandler(APIHandler):\n"
    '    """Starts the MCP server on the first consumer\'s request and answers before it loads."""\n'
    "\n"
    "    @tornado.web.authenticated\n"
    "    def post(self):\n"
    "        request_start = self.settings.get(SETTINGS_REQUEST_START)\n"
    "        if not callable(request_start):\n"
    "            self.set_status(503)\n"
    '            self.finish({"message": "on-demand MCP start is unavailable"})\n'
    "            return\n"
    "        request_start()\n"
    "        self.set_status(202)\n"
    '        self.finish({"status": "starting"})\n'
)

CLASS_NAME_ANCHOR = (
    '    name = "jupyter_server_mcp"\n'
    '    description = "Jupyter Server extension providing MCP server for tool registration"\n'
)
CLASS_WITH_HANDLERS = (
    '    name = "jupyter_server_mcp"\n'
    '    description = "Jupyter Server extension providing MCP server for tool registration"\n'
    "\n"
    '    handlers = [(r"/api/mcp/start", McpStartHandler)]\n'
)

INITIALIZE_SETTINGS_ANCHOR = (
    "    def initialize_settings(self):\n"
    '        """Initialize settings for the extension."""\n'
    "        # Configuration is handled by traitlets\n"
)
INITIALIZE_SETTINGS_PATCHED = (
    "    def initialize_settings(self):\n"
    '        """Install the on-demand trigger; the MCP stack itself starts on first demand."""\n'
    "        self._on_demand = OnDemandStart(self._start_mcp_once, self._mcp_running)\n"
    "        self.settings[SETTINGS_REQUEST_START] = self._request_start\n"
    "        self.settings[SETTINGS_PORT] = self.mcp_port\n"
    "\n"
    "    def _request_start(self):\n"
    "        return self._on_demand.request()\n"
    "\n"
    "    def _mcp_running(self) -> bool:\n"
    "        return self.mcp_server_task is not None and not self.mcp_server_task.done()\n"
    "\n"
    "    async def ensure_started(self):\n"
    '        """Start the MCP server once, awaiting the same attempt as any concurrent caller."""\n'
    "        await self._on_demand.ensure_started()\n"
)

START_EXTENSION_ANCHOR = (
    "    async def start_extension(self):\n"
    '        """Start the extension - called after Jupyter Server starts."""\n'
    "        try:\n"
    "            port_desc = (\n"
    '                "an ephemeral port" if self.mcp_port == 0 else f"port {self.mcp_port}"\n'
    "            )\n"
    "            self.log.info(f\"Starting MCP server '{self.mcp_name}' on {port_desc}\")\n"
    "\n"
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
    "\n"
    "            # Start the MCP server in a background task\n"
    "            self.mcp_server_task = asyncio.create_task(\n"
    "                self.mcp_server_instance.start_server()\n"
    "            )\n"
    "\n"
    "            await self._confirm_mcp_server_started()\n"
    "\n"
    '            bound_port = getattr(self.mcp_server_instance, "port", self.mcp_port)\n'
    "            registered_count = len(self.mcp_server_instance._registered_tools)\n"
    '            self.log.info(f"✅ MCP server started on port {bound_port}")\n'
    '            self.log.info(f"Total registered tools: {registered_count}")\n'
    "\n"
    "            self._publish_runtime_info()\n"
    "\n"
    "        except Exception as e:\n"
    "            if self.mcp_server_task and not self.mcp_server_task.done():\n"
    "                self.mcp_server_task.cancel()\n"
    "                with contextlib.suppress(asyncio.CancelledError):\n"
    "                    await self.mcp_server_task\n"
    "\n"
    "            self._clear_runtime_info()\n"
    "            self.mcp_server_task = None\n"
    "            self.mcp_server_instance = None\n"
    '            self.log.error(f"Failed to start MCP server: {e}")\n'
    "            raise\n"
)
START_EXTENSION_PATCHED = (
    "    async def start_extension(self):\n"
    '        """Leave the MCP stack unloaded at server start; the first consumer starts it."""\n'
    '        self.log.info("MCP server starts on demand")\n'
    "\n"
    "    async def _start_mcp_once(self):\n"
    '        """Build and start the MCP server on a worker thread; callers share this attempt."""\n'
    "        try:\n"
    "            port_desc = (\n"
    '                "an ephemeral port" if self.mcp_port == 0 else f"port {self.mcp_port}"\n'
    "            )\n"
    "            self.log.info(f\"Starting MCP server '{self.mcp_name}' on {port_desc}\")\n"
    "\n"
    "            await asyncio.to_thread(self._prepare_mcp_server)\n"
    "\n"
    "            # Start the MCP server in a background task\n"
    "            self.mcp_server_task = asyncio.create_task(\n"
    "                self.mcp_server_instance.start_server()\n"
    "            )\n"
    "\n"
    "            await self._confirm_mcp_server_started()\n"
    "\n"
    '            bound_port = getattr(self.mcp_server_instance, "port", self.mcp_port)\n'
    "            registered_count = len(self.mcp_server_instance._registered_tools)\n"
    '            self.log.info(f"✅ MCP server started on port {bound_port}")\n'
    '            self.log.info(f"Total registered tools: {registered_count}")\n'
    "\n"
    "            self._publish_runtime_info()\n"
    "\n"
    "        except Exception as e:\n"
    "            if self.mcp_server_task and not self.mcp_server_task.done():\n"
    "                self.mcp_server_task.cancel()\n"
    "                with contextlib.suppress(asyncio.CancelledError):\n"
    "                    await self.mcp_server_task\n"
    "\n"
    "            self._clear_runtime_info()\n"
    "            self.mcp_server_task = None\n"
    "            self.mcp_server_instance = None\n"
    '            self.log.error(f"Failed to start MCP server: {e}")\n'
    "            raise\n"
    "\n"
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
)


def extension_path() -> pathlib.Path:
    found = importlib.util.find_spec("jupyter_server_mcp")
    if found is None or found.origin is None:
        sys.exit(f"jupyter_server_mcp has no file origin, expected an installed package: {found!r}")
    return pathlib.Path(found.origin).with_name("extension.py")


def replace_once(source: str, old: str, new: str) -> str:
    count = source.count(old)
    if count != 1:
        sys.exit(f"extension.py holds {count} copies of {old.splitlines()[0]!r}, expected exactly 1")
    return source.replace(old, new)


def patch(source: str) -> str:
    """Return `source` with the MCP extension starting on demand instead of at server start."""
    source = replace_once(source, MODULE_SCOPE_IMPORT, "\n")
    source = replace_once(source, RUNTIME_IMPORT_ANCHOR, TRIGGER_IMPORTS_AND_HANDLER)
    source = replace_once(source, CLASS_NAME_ANCHOR, CLASS_WITH_HANDLERS)
    source = replace_once(source, INITIALIZE_SETTINGS_ANCHOR, INITIALIZE_SETTINGS_PATCHED)
    return replace_once(source, START_EXTENSION_ANCHOR, START_EXTENSION_PATCHED)


def main() -> None:
    path = extension_path()
    patched = patch(path.read_text())
    compile(patched, str(path), "exec")
    path.write_text(patched)
    print(f"moved MCP server start to first demand in {path}")


if __name__ == "__main__":
    main()
