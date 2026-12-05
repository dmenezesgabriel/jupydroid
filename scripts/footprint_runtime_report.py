#!/usr/bin/env python3
"""The Space runtime's boot and idle footprint, one table per cycle and a median across them.

A cycle directory `scripts/footprint-runtime-driver.sh` writes holds the logcat captured from the
Run tap through the notebook's first cell, and `idle/`, the process sample
`read_space_processes.py` reads. This composes the two: the app's own stages give the server's start
and the kernel's spawn and handshake, and the sample gives each role's PSS, RSS and idle CPU.

The intervals are the stage marks `cold_path_report.py` already parses, reused rather than parsed
again, so a stage name has one home. A stage missing from a cycle is a run that never reached it:
the server's start and the kernel's spawn are required and name the missing stage, while the
socket handshake is printed `n/a` because a kernel that started but never connected is a reading of
its own, not a reason to lose the cycle.

**A measurement, not a gate.** It reports what it read and exits 0.

    python3 scripts/footprint_runtime_report.py runtime-<device>-<label>

Tests in footprint_runtime_report_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys
from statistics import median

from cold_path_report import marks_of
from read_space_processes import RoleTotal, Sample, role_totals, sample_of

_DAY_MS = 86_400_000


@dataclasses.dataclass(frozen=True)
class BootReading:
    """What one cycle's stages say the runtime's start cost, in milliseconds."""

    server_ms: int
    spare_ms: int | None
    kernel_spawn_ms: int
    kernel_handshake_ms: int | None


@dataclasses.dataclass(frozen=True)
class CycleReading:
    """One cycle: its label, its boot and the idle sample its notebook and terminal settled into."""

    label: str
    boot: BootReading
    sample: Sample


def _text(directory: pathlib.Path, name: str) -> str:
    path = directory / name
    if not path.is_file():
        raise ValueError(f"no {name} in {directory}; expected a measured cycle to hold {name}")
    return path.read_text(encoding="utf-8")


def _gap(marks: dict[str, int], start: str, end: str) -> int:
    missing = next((stage for stage in (start, end) if stage not in marks), None)
    if missing is not None:
        raise ValueError(f"no {missing} stage in the logcat; expected a run that reached it")
    # The marks are milliseconds of day, so a window across midnight reads as a day plus its length.
    return (marks[end] - marks[start]) % _DAY_MS


def _optional_gap(marks: dict[str, int], start: str, end: str) -> int | None:
    return None if start not in marks or end not in marks else _gap(marks, start, end)


def boot_of(logcat: str) -> BootReading:
    """One cycle's server start, kernel spawn and socket handshake, from its stage lines.

    ```
    boot_of(capture).server_ms  # -> 11500
    ```
    """
    marks = marks_of(logcat)
    server_ms = _gap(marks, "server.starting", "server.listening")
    spare_ms = _optional_gap(marks, "server.listening", "kernel.spare.started")
    spawn_ms = _gap(marks, "kernel.session.requested", "kernel.session.opened")
    handshake_ms = _optional_gap(marks, "kernel.socket.opened", "kernel.socket.connected")
    return BootReading(
        server_ms=server_ms,
        spare_ms=spare_ms,
        kernel_spawn_ms=spawn_ms,
        kernel_handshake_ms=handshake_ms,
    )


def cycles_of(root: pathlib.Path) -> list[CycleReading]:
    """Every `cycle-<n>` directory under [root], in name order, as a boot and an idle sample."""
    cycles = sorted((path for path in root.glob("cycle-*") if path.is_dir()), key=lambda path: path.name)
    if not cycles:
        raise ValueError(f"no cycle-* directory under {root}; expected one directory per runtime cycle")
    return [
        CycleReading(
            label=cycle.name,
            boot=boot_of(_text(cycle, "logcat.txt")),
            sample=sample_of(cycle / "idle"),
        )
        for cycle in cycles
    ]


def _boot_row(label: str, value: int | None) -> str:
    return f"  {label:<34}: {'n/a' if value is None else f'{value} ms'}"


def _role_row(total: RoleTotal, share: str) -> str:
    return (
        f"  {total.role:<14} {total.pss_kb:>8} {total.rss_kb:>8} {total.cpu_ms:>8.1f} "
        f"{total.cpu_percent:>8.3f} {share:>7}"
    )


def _role_header() -> str:
    return f"  {'role':<14} {'PSS kB':>8} {'RSS kB':>8} {'CPU ms':>8} {'% core':>8} {'cycles':>7}"


def _boot_lines(boot: BootReading) -> list[str]:
    return [
        _boot_row("server.starting -> listening", boot.server_ms),
        _boot_row("kernel spare ready after listening", boot.spare_ms),
        _boot_row("kernel requested -> opened", boot.kernel_spawn_ms),
        _boot_row("kernel socket -> connected", boot.kernel_handshake_ms),
    ]


def _cycle_lines(cycle: CycleReading) -> list[str]:
    return (
        [f"== {cycle.label}"]
        + _boot_lines(cycle.boot)
        + [
            _role_header(),
            *(_role_row(total, "1/1") for total in role_totals(cycle.sample)),
        ]
    )


def _median_int(values: list[int]) -> int:
    return int(median(values))


def _median_role(role: str, measured: list[RoleTotal]) -> RoleTotal:
    return RoleTotal(
        role=role,
        pss_kb=_median_int([total.pss_kb for total in measured]),
        rss_kb=_median_int([total.rss_kb for total in measured]),
        cpu_ms=float(f"{median(total.cpu_ms for total in measured):.1f}"),
        cpu_percent=float(f"{median(total.cpu_percent for total in measured):.3f}"),
    )


def _median_lines(cycles: list[CycleReading]) -> list[str]:
    handshakes = [cycle.boot.kernel_handshake_ms for cycle in cycles if cycle.boot.kernel_handshake_ms is not None]
    spares = [cycle.boot.spare_ms for cycle in cycles if cycle.boot.spare_ms is not None]
    lines = [
        f"== median of {len(cycles)} cycles",
        _boot_row("server.starting -> listening", _median_int([cycle.boot.server_ms for cycle in cycles])),
        _boot_row("kernel spare ready after listening", _median_int(spares) if spares else None),
        _boot_row("kernel requested -> opened", _median_int([cycle.boot.kernel_spawn_ms for cycle in cycles])),
        _boot_row("kernel socket -> connected", _median_int(handshakes) if handshakes else None),
    ]
    per_cycle = [(cycle, role_totals(cycle.sample)) for cycle in cycles]
    roles = sorted({total.role for _, totals in per_cycle for total in totals})
    lines.append(_role_header())
    for role in roles:
        measured = [total for _, totals in per_cycle for total in totals if total.role == role]
        lines.append(_role_row(_median_role(role, measured), f"{len(measured)}/{len(cycles)}"))
    return lines


def report(cycles: list[CycleReading]) -> str:
    """Every cycle's boot and role totals, then their medians."""
    lines: list[str] = []
    for cycle in cycles:
        lines.extend(_cycle_lines(cycle))
    lines.extend(_median_lines(cycles))
    return "\n".join(lines)


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <driver-output-directory>")
    root = pathlib.Path(arguments[0])
    print(report(cycles_of(root)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
