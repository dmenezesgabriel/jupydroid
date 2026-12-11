"""Proves FASTMCP_CHECK_FOR_UPDATES=off keeps a Space's server boot off PyPI.

Run at image build time with the value the app sets on the server process
(`app/src/main/java/com/jupydroid/app/data/space/JupyterServerLauncher.kt`, `mcpServerEnvironment`),
so the setting under test is the one that ships. fastmcp's banner asks `check_for_newer_version()`
before uvicorn serves, and the default (`"stable"`) makes that a synchronous
`httpx2.get(PYPI_URL, timeout=2.0)` on the loop that answers `api/status`
(`usr/lib/python3.12/site-packages/fastmcp/utilities/version_check.py`); `"off"` returns before the
disk cache and before the request.

Every outbound connection is refused here by name, so a probe that stopped proving anything fails
instead of passing quietly: the same script with the variable unset is what shows the guard catches
a real one.
"""

import importlib
import socket
from collections.abc import Callable
from types import ModuleType
from typing import Any, NoReturn


def refuse_connection(_socket: socket.socket, address: object) -> NoReturn:
    raise AssertionError(f"connected to {address!r} with FASTMCP_CHECK_FOR_UPDATES=off; expected no request")


# The signature `socket.socket.connect` is declared with is not the one a refusal needs, and widening
# the value is exactly the interposition this probe is: `Any` here, not a cast around the call site.
REFUSING_CONNECT: Callable[..., Any] = refuse_connection


def fastmcp_behind_the_guard() -> ModuleType:
    """fastmcp imported with every outbound connection refused, so its import is proven offline."""
    socket.socket.connect = REFUSING_CONNECT  # type: ignore[method-assign]
    return importlib.import_module("fastmcp")


def main() -> None:
    fastmcp = fastmcp_behind_the_guard()
    # The check is asked first because the request it would make is this probe's subject: with the
    # variable unset, the guard fires from inside it, which is what proves the probe can fail.
    newer = importlib.import_module("fastmcp.utilities.version_check").check_for_newer_version()
    setting = fastmcp.settings.check_for_updates
    assert setting == "off", (
        f"fastmcp.settings.check_for_updates is {setting!r}; expected 'off' from FASTMCP_CHECK_FOR_UPDATES=off"
    )
    assert newer is None, f"check_for_newer_version() answered {newer!r} with the check off; expected None"
    print("FASTMCP_CHECK_FOR_UPDATES=off: fastmcp imports and its banner's check makes no request")


main()
