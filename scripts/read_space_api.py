#!/usr/bin/env python3
"""The running Space's port and token, read from the line a notebook cell prints.

The installed release is not debuggable, so `run-as` cannot read
`files/spaces/base/run/jpserver-<pid>.json`; a process inside the Space can, and the kernel cell
prints the file's `port` and `token` on one marked line so the host can forward the port and reach
the server's contents API. The token is a credential, so the evidence holding the line is scrubbed
with `scripts/scrub_device_secrets.py` before anything is committed.

**A measurement, not a gate.** It parses a capture it is given and exits 0.

    python3 scripts/read_space_api.py cell.txt
    # -> http://127.0.0.1:41234/

Tests in read_space_api_test.py.
"""

from __future__ import annotations

import dataclasses
import json
import pathlib
import sys

MARKER = "SPACE-API "


@dataclasses.dataclass(frozen=True)
class SpaceApi:
    """The port the server bound on the device and the token this launch minted."""

    port: int
    token: str

    @property
    def base_url(self) -> str:
        """The forwarded loopback address a host request uses for [port]."""
        return f"http://127.0.0.1:{self.port}/"


def _line_of(text: str) -> str:
    for line in text.splitlines():
        if line.startswith(MARKER):
            return line[len(MARKER) :].strip()
    raise ValueError(
        f"no line starts with {MARKER!r} in the cell output; "
        f'expected {MARKER!r} followed by {{"port": <n>, "token": "<hex>"}}'
    )


def api_of(text: str) -> SpaceApi:
    """The port and token on the cell's marker line.

    ```
    api_of('SPACE-API {"port": 41234, "token": "ab"}\\\\n').port  # -> 41234
    ```
    """
    payload = _line_of(text)
    try:
        parsed = json.loads(payload)
    except json.JSONDecodeError as broken:
        raise ValueError(
            f"the SPACE-API line {MARKER + payload!r} is not JSON; "
            f'expected {{"port": <n>, "token": "<hex>"}}: {broken.msg}'
        ) from broken
    missing = next((key for key in ("port", "token") if key not in parsed), None)
    if missing is not None:
        raise ValueError(
            f"the SPACE-API line {MARKER + payload!r} has no {missing!r}; expected both 'port' and 'token'"
        )
    return SpaceApi(port=int(parsed["port"]), token=str(parsed["token"]))


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <cell-output>")
    api = api_of(pathlib.Path(arguments[0]).read_text(encoding="utf-8"))
    print(f"{api.base_url} on device port {api.port}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
