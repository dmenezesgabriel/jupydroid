#!/usr/bin/env python3
"""What the Space's own processes hold at idle, read from the platform's counters.

The installed release is not debuggable, so `ProcessFootprint` cannot run in its process; the same
four numbers are readable from outside it. `ps -A -o PID,PPID,RSS,ARGS` names each process and its
arguments, `dumpsys meminfo <pid>` reports its `TOTAL PSS`/`TOTAL RSS`, and two `/proc/<pid>/stat`
snapshots give its user plus system CPU time (`proc(5)`, fields 14 and 15), which
`scripts/read_app_cpu.py` converts.

A process is attributed by its arguments, because the probe's set is what a Space runs: the server
(`-m jupyter_server`), its kernel(s) (`-m jupydroid_kernel`), the language server (`pylsp`) and a
terminal (the shell a Space spawns). Each rides a proot wrapper, so a role has a `proot` row and a
`guest` row; the wrapper is counted because `ProcessFootprint` counts it with its tracee.

**A measurement, not a gate.** It reports the readings and exits 0.

    adb shell ps -A -o PID,PPID,RSS,ARGS > idle/ps-before.txt
    adb shell cat /proc/4073/stat > idle/stat-4073-before.txt
    adb shell dumpsys meminfo 4073 > idle/meminfo-4073.txt
    python3 scripts/read_space_processes.py idle

Tests in read_space_processes_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import re
import sys

from read_app_cpu import CpuSample, cpu_between

_PROOT = "libproot.so"
_SHELLS = frozenset({"ash", "bash", "dash", "fish", "mksh", "sh", "zsh"})
_TOTALS = re.compile(r"TOTAL PSS:\s*(\d+)\s+TOTAL RSS:\s*(\d+)\s+TOTAL SWAP (?:PSS|\(KB\)):\s*(\d+)")


@dataclasses.dataclass(frozen=True)
class ProcessEntry:
    """One `ps` row: the process, its parent, the resident size it reports and its arguments."""

    pid: int
    ppid: int
    rss_kb: int
    arguments: str


@dataclasses.dataclass(frozen=True)
class MemoryTotals:
    """A process's `dumpsys meminfo` summary, in kilobytes.

    The platform spells the third figure `TOTAL SWAP PSS` for a pid it tracks as an app and
    `TOTAL SWAP (KB)` for a bare pid; both are its swapped share, and neither is the PSS.
    """

    pss_kb: int
    rss_kb: int
    swap_kb: int


@dataclasses.dataclass(frozen=True)
class ProcessReading:
    """One Space process at one idle state: what it is, what it holds, what it spent."""

    role: str
    kind: str
    pid: int
    memory: MemoryTotals
    cpu: CpuSample


@dataclasses.dataclass(frozen=True)
class Sample:
    """One measured idle state: the window's length and the process it holds."""

    elapsed_seconds: float
    readings: tuple[ProcessReading, ...]


@dataclasses.dataclass(frozen=True)
class RoleTotal:
    """One role's processes added up: the row a footprint is read from."""

    role: str
    pss_kb: int
    rss_kb: int
    cpu_ms: float
    cpu_percent: float


def _number(value: str, field: str, line: str) -> int:
    if not value.isdigit():
        raise ValueError(f"{field} in ps line {line!r} is {value!r}; expected a decimal number")
    return int(value)


def entries_of(ps_text: str) -> list[ProcessEntry]:
    """Every process of a `ps -A -o PID,PPID,RSS,ARGS` capture, in the order the device listed them.

    ```
    entries_of(capture)[0].pid  # -> 4072
    ```
    """
    entries: list[ProcessEntry] = []
    for line in ps_text.splitlines():
        if not line.strip():
            continue
        fields = line.split(None, 3)
        if fields[0] == "PID":
            continue
        if len(fields) != 4:
            raise ValueError(f"ps line {line!r} has {len(fields)} fields; expected 'PID, PPID, RSS, ARGS'")
        entries.append(
            ProcessEntry(
                pid=_number(fields[0], "PID", line),
                ppid=_number(fields[1], "PPID", line),
                rss_kb=_number(fields[2], "RSS", line),
                arguments=fields[3],
            )
        )
    return entries


def _shell_program(arguments: str) -> bool:
    """Whether the process's last argument is a shell binary - a Space terminal's guest or its proot."""
    fields = arguments.split()
    program = fields[-1].rsplit("/", 1)[-1].lstrip("-") if fields else ""
    return program in _SHELLS


def role_of(arguments: str) -> str | None:
    """What part of a Space the process is, or `None` when it is not one of them.

    ```
    role_of("python3.12 -m jupydroid_kernel -f /run/kernel-b800.json")  # -> "kernel"
    ```
    """
    if "-m jupyter_server" in arguments:
        return "server"
    if "-m jupydroid_kernel" in arguments:
        return "kernel"
    if "pylsp" in arguments:
        return "language-server"
    if _shell_program(arguments):
        return "terminal"
    return None


def kind_of(arguments: str) -> str:
    """`proot` for the wrapper a launcher starts, `guest` for the program it traces."""
    return "proot" if _PROOT in arguments else "guest"


def memory_totals_of(meminfo_text: str) -> MemoryTotals:
    """The three `TOTAL` figures of one process's `dumpsys meminfo <pid>` capture.

    ```
    memory_totals_of(capture).pss_kb  # -> 358
    ```
    """
    found = _TOTALS.search(meminfo_text)
    if found is None:
        raise ValueError(
            "no 'TOTAL PSS: <n> TOTAL RSS: <n> TOTAL SWAP PSS: <n>' (or 'TOTAL SWAP (KB)') in the "
            f"dumpsys meminfo output; expected one process's summary, got {meminfo_text[:200]!r}"
        )
    pss_kb, rss_kb, swap_kb = (int(group) for group in found.groups())
    return MemoryTotals(pss_kb=pss_kb, rss_kb=rss_kb, swap_kb=swap_kb)


def _required(directory: pathlib.Path, name: str) -> str:
    path = directory / name
    if not path.is_file():
        raise ValueError(f"no {name} in {directory}; expected a measured idle state to hold {name}")
    return path.read_text(encoding="utf-8")


def _clock_ticks(directory: pathlib.Path) -> int:
    text = _required(directory, "clock-ticks.txt").strip()
    if not text.isdigit() or int(text) <= 0:
        raise ValueError(f"clock-ticks.txt in {directory} is {text!r}; expected 'getconf CLK_TCK', a positive integer")
    return int(text)


def _reading(
    directory: pathlib.Path, entry: ProcessEntry, role: str, elapsed: float, clock_ticks: int
) -> ProcessReading:
    return ProcessReading(
        role=role,
        kind=kind_of(entry.arguments),
        pid=entry.pid,
        memory=memory_totals_of(_required(directory, f"meminfo-{entry.pid}.txt")),
        cpu=cpu_between(
            _required(directory, f"stat-{entry.pid}-before.txt"),
            _required(directory, f"stat-{entry.pid}-after.txt"),
            elapsed,
            clock_ticks,
        ),
    )


def sample_of(directory: pathlib.Path) -> Sample:
    """One idle state directory, as its Space processes' readings.

    ```
    sample_of(pathlib.Path("cycle-1/idle")).readings[0].role  # -> "kernel"
    ```
    """
    elapsed = float(_required(directory, "elapsed-seconds.txt").strip())
    clock_ticks = _clock_ticks(directory)
    readings: list[ProcessReading] = []
    for entry in entries_of(_required(directory, "ps-before.txt")):
        role = role_of(entry.arguments)
        if role is None:
            continue
        readings.append(_reading(directory, entry, role, elapsed, clock_ticks))
    if not readings:
        raise ValueError(
            f"no Space process in {directory / 'ps-before.txt'}; expected a server, kernel, language server or shell"
        )
    return Sample(elapsed_seconds=elapsed, readings=tuple(sorted(readings, key=lambda r: (r.role, r.kind, r.pid))))


def role_totals(sample: Sample) -> list[RoleTotal]:
    """Each role's processes added up, alphabetically: what the role costs while nobody uses it.

    ```
    {total.role: total.pss_kb for total in role_totals(sample)}["server"]  # -> 716
    ```
    """
    totals: list[RoleTotal] = []
    for role in sorted({reading.role for reading in sample.readings}):
        members = [reading for reading in sample.readings if reading.role == role]
        cpu_ms = sum(member.cpu.total_ms for member in members)
        totals.append(
            RoleTotal(
                role=role,
                pss_kb=sum(member.memory.pss_kb for member in members),
                rss_kb=sum(member.memory.rss_kb for member in members),
                cpu_ms=cpu_ms,
                cpu_percent=cpu_ms / (sample.elapsed_seconds * 1_000.0) * 100.0,
            )
        )
    return totals


def _subtotal(total: RoleTotal) -> str:
    return (
        f"{total.role:<15} {'subtotal':<6} {'':>6} {total.pss_kb:>9} {total.rss_kb:>8} "
        f"{total.cpu_ms:>8.1f} {total.cpu_percent:>9.3f}"
    )


def _process_row(reading: ProcessReading) -> str:
    return (
        f"{reading.role:<15} {reading.kind:<6} {reading.pid:>6} {reading.memory.pss_kb:>9} "
        f"{reading.memory.rss_kb:>8} {reading.cpu.total_ms:>8.1f} {reading.cpu.percent:>9.3f}"
    )


def report(label: str, sample: Sample) -> str:
    """One idle state as a table: every Space process, then each role's subtotal."""
    rows = [
        f"{label}: {sample.elapsed_seconds:.1f} s idle window",
        f"{'role':<15} {'kind':<6} {'pid':>6} {'PSS kB':>9} {'RSS kB':>8} {'CPU ms':>8} {'% core':>9}",
    ]
    rows.extend(_process_row(reading) for reading in sample.readings)
    rows.extend(_subtotal(total) for total in role_totals(sample))
    return "\n".join(rows)


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <idle-state-dir>")
    directory = pathlib.Path(arguments[0])
    print(report(directory.name, sample_of(directory)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
