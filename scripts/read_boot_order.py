#!/usr/bin/env python3
"""Which side of the socket a server's persona-manager load is on, read from the server's own log.

`jupyter_server` imports every enabled extension package before it binds, and then serves. So a
start whose persona manager registered *before* the first answered request paid that extension's
import on the path a Run waits on, and one whose registration follows the answer did not. The log
already carries all three facts, at INFO for the registration and at DEBUG for the answer:

    [I ... ServerApp] Extension package jupyter_ai_persona_manager took 0.8728s to import
    [I ... PersonaManagerExtension] Registered jupyter_ai_persona_manager server extension
    [D ... ServerApp] 200 GET /api/status (06691e7e@127.0.0.1) 6.10ms

Usage, against a start's log (a Space's `run/jupyter_server-*.log`, or a copy pulled off a device):

    python3 scripts/read_boot_order.py jupyter_server.log

The report names every line it judged, and the exit code is the verdict: 0 when the answer came
first, 1 when the registration did. A log with no answered `api/status`, or with no registration,
is refused with the line it wanted rather than reported as either.

Tests in read_boot_order_test.py.
"""

from __future__ import annotations

import dataclasses
import re
import sys
from collections.abc import Sequence

IMPORTED = re.compile(r"Extension package jupyter_ai_persona_manager took ([0-9.]+)s to import")
REGISTERED = "Registered jupyter_ai_persona_manager server extension"
ANSWERED = " 200 GET /api/status "


@dataclasses.dataclass(frozen=True)
class BootOrder:
    """The three lines that decide it, 1-based; the import may be unlogged under 0.1 s."""

    import_line: int | None
    import_seconds: float | None
    registration_line: int
    answer_line: int

    @property
    def load_precedes_the_answer(self) -> bool:
        """True when the registration sits on an earlier line than the first answered request."""
        return self.registration_line < self.answer_line


def line_with(lines: list[str], marker: str) -> int | None:
    """The 1-based line holding `marker`, or None."""
    at = next((index for index, line in enumerate(lines) if marker in line), None)
    return None if at is None else at + 1


def required_line(lines: list[str], marker: str) -> int:
    """The 1-based line holding `marker`; a log without it is refused with what was wanted."""
    found = line_with(lines, marker)
    if found is None:
        raise ValueError(f"no {marker.strip()!r} in {len(lines)} line(s); expected the server's own log line")
    return found


def order_in(log: str) -> BootOrder:
    """The three facts, from one start's log.

    ```
    order_in(open("jupyter_server.log").read()).load_precedes_the_answer
    ```
    """
    lines = log.splitlines()
    imported = next((IMPORTED.search(line) for line in lines if IMPORTED.search(line)), None)
    return BootOrder(
        import_line=line_with(lines, "Extension package jupyter_ai_persona_manager took"),
        import_seconds=None if imported is None else float(imported.group(1)),
        registration_line=required_line(lines, REGISTERED),
        answer_line=required_line(lines, ANSWERED),
    )


def verdict(order: BootOrder) -> str:
    """One line saying which side of the answer the load is on."""
    if order.load_precedes_the_answer:
        return "the persona manager registered before the socket answered: its load is on the boot path"
    return "the socket answered before the persona manager registered: its load is behind it"


def exit_code(order: BootOrder) -> int:
    """0 when the answer came first, 1 when the registration did."""
    return 1 if order.load_precedes_the_answer else 0


def report(order: BootOrder) -> str:
    """The printable table: each judged line, then the verdict."""
    imported = (
        "not logged (under 0.1 s, which the server logs at DEBUG)"
        if order.import_line is None
        else f"line {order.import_line}  {order.import_seconds:.4f} s"
    )
    return "\n".join(
        [
            f"persona import   {imported}",
            f"registration     line {order.registration_line}",
            f"first answer     line {order.answer_line}",
            f"verdict          {verdict(order)}",
        ]
    )


def main(argv: Sequence[str]) -> int:
    if len(argv) != 1:
        raise SystemExit(f"usage: read_boot_order.py <jupyter_server.log>; got {list(argv)}")
    order = order_in(open(argv[0], encoding="utf-8", errors="replace").read())
    print(report(order))
    return exit_code(order)


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
