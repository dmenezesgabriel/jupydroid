"""Proves importing jupyter_server_mcp loads neither fastmcp nor uvicorn, and carries the on-demand trigger.

Run at image build time, after the strip, so the bytecode tested is the bytecode shipped. A server
start imports every enabled extension before it writes the runtime file the app waits on, and
jupyter_server_mcp was 3.90 s of that on the tablet, almost all of it in `extension.py` importing
`MCPServer` (fastmcp, uvicorn, starlette) at module scope. `mcp_on_demand_patch.py` keeps that import
inside the worker-thread preparation and installs the first-demand start (ADR-0242). The probe checks
the class carries the trigger and the authenticated start route; `server_serves_during_mcp_load_probe.py`
then proves a real server leaves the stack unloaded until requested and serves while it loads.
"""

import sys

import jupyter_server.serverapp  # noqa: F401 - the server has loaded it before any extension
import jupyter_server_mcp  # noqa: F401
from jupyter_server_mcp.extension import MCPExtensionApp

HEAVY = ("fastmcp", "uvicorn", "starlette", "mcp")


def loaded_heavy_modules() -> list[str]:
    return sorted(name for name in sys.modules if name.split(".")[0] in HEAVY)


at_import = loaded_heavy_modules()
assert not at_import, f"importing jupyter_server_mcp loaded {at_import[:5]}, expected none of {HEAVY}"
assert callable(MCPExtensionApp.start_extension), "MCPExtensionApp has no start_extension"
assert callable(getattr(MCPExtensionApp, "ensure_started", None)), "MCPExtensionApp has no ensure_started trigger"
routes = dict(getattr(MCPExtensionApp, "handlers", []))
assert "/api/mcp/start" in routes, f"MCPExtensionApp.handlers has no /api/mcp/start route: {sorted(routes)}"
print(f"jupyter_server_mcp imports without {', '.join(HEAVY)}, and carries the on-demand start route")
