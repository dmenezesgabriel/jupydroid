#!/usr/bin/env python3
"""What the app process spent, read from two `/proc/<pid>/stat` snapshots.

Android charges a process in clock ticks, fields 14 (`utime`) and 15 (`stime`) of
`/proc/<pid>/stat` (proc(5)); `/proc/<pid>/stat` itself is readable without root or a debuggable
package, which is why the release build can be measured this way. The interval is the driver's
own wall time between the two snapshots, so a janky reading includes the time the process was
scheduled out.

**A measurement, not a gate.** It reports the ticks as milliseconds and the share of one core,
and exits 0.

    adb shell cat /proc/<pid>/stat > 02-scroll/cpu-before.stat
    ...
    python3 scripts/read_app_cpu.py 02-scroll 03-edit

Tests in read_app_cpu_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys
from statistics import median

#: Field 3 is `state`, the first field after the command name; `utime` and `stime` are 14 and 15.
_FIRST_FIELD_AFTER_COMMAND = 3
_UTIME_FIELD = 14
_STIME_FIELD = 15
_UTIME_INDEX = _UTIME_FIELD - _FIRST_FIELD_AFTER_COMMAND
_STIME_INDEX = _STIME_FIELD - _FIRST_FIELD_AFTER_COMMAND
_MS_PER_SECOND = 1_000.0


@dataclasses.dataclass(frozen=True)
class CpuTicks:
    """One snapshot's user and system clock ticks, summed over the process's threads."""

    user: int
    system: int

    @property
    def total(self) -> int:
        return self.user + self.system


@dataclasses.dataclass(frozen=True)
class CpuSample:
    """What a process spent between two snapshots, and how much of one core that was."""

    user_ms: float
    system_ms: float
    total_ms: float
    percent: float


def ticks_of(stat: str) -> CpuTicks:
    """The user and system ticks in one `/proc/<pid>/stat` line.

    ```
    ticks_of(open("02-scroll/cpu-after.stat").read())  # -> CpuTicks(user=140, system=70)
    ```
    """
    if ")" not in stat:
        raise ValueError(
            f"no '(command name)' in the /proc/<pid>/stat line; expected '<pid> (<command>) <fields>'; "
            f"got {stat[:200]!r}"
        )
    fields = stat[stat.rindex(")") + 1 :].split()
    if len(fields) <= _STIME_INDEX:
        raise ValueError(
            "no utime/stime in the /proc/<pid>/stat line; expected at least 15 fields, fields 14 and 15 "
            f"being utime and stime; got {len(fields) + _FIRST_FIELD_AFTER_COMMAND - 1} after the command "
            f"name ({stat[:200]!r})"
        )
    return CpuTicks(user=int(fields[_UTIME_INDEX]), system=int(fields[_STIME_INDEX]))


def cpu_between(before: str, after: str, elapsed_seconds: float, clock_ticks: int) -> CpuSample:
    """The CPU one process spent between two snapshots over [elapsed_seconds].

    ```
    cpu_between(before, after, 2.0, 100)  # -> CpuSample(400.0, 200.0, 600.0, 30.0)
    ```
    """
    if elapsed_seconds <= 0:
        raise ValueError(f"elapsed_seconds must be positive to divide the ticks by time; got {elapsed_seconds!r}")
    if clock_ticks <= 0:
        raise ValueError(f"clock_ticks must be positive to convert ticks to ms; got {clock_ticks!r}")
    start, end = ticks_of(before), ticks_of(after)
    if end.user < start.user or end.system < start.system:
        raise ValueError(
            "the after snapshot is not after the before snapshot; expected each tick count to grow; "
            f"got (user, system) before {(start.user, start.system)} and after {(end.user, end.system)}"
        )
    user_ms = (end.user - start.user) * _MS_PER_SECOND / clock_ticks
    system_ms = (end.system - start.system) * _MS_PER_SECOND / clock_ticks
    total_ms = user_ms + system_ms
    return CpuSample(
        user_ms=user_ms,
        system_ms=system_ms,
        total_ms=total_ms,
        percent=total_ms / (elapsed_seconds * _MS_PER_SECOND) * 100.0,
    )


def _required(state_dir: pathlib.Path, name: str) -> str:
    path = state_dir / name
    if not path.is_file():
        raise ValueError(f"no {name} in {state_dir}; expected a measured state directory to hold {name}")
    return path.read_text(encoding="utf-8")


def elapsed_of(state_dir: pathlib.Path) -> float:
    """The driver's wall time for one state, in seconds."""
    return float(_required(state_dir, "cpu-elapsed.txt").strip())


def sample_of(state_dir: pathlib.Path) -> CpuSample:
    """One measured state directory's two snapshots and its interval, as a reading.

    ```
    sample_of(pathlib.Path("02-scroll")).total_ms  # -> 600.0
    ```
    """
    return cpu_between(
        _required(state_dir, "cpu-before.stat"),
        _required(state_dir, "cpu-after.stat"),
        elapsed_of(state_dir),
        int(_required(state_dir, "cpu-clock-ticks.txt").strip()),
    )


def _median_cell(values: list[float], decimals: int = 1) -> str:
    middle = median(values)
    return f"{middle:.{decimals}f}"


def report(samples: list[tuple[str, float, CpuSample]]) -> str:
    """One row per state, then the median row when there is more than one."""
    rows = [f"{'state':<14} {'seconds':>8} {'user_ms':>9} {'system_ms':>10} {'total_ms':>9} {'percent':>8}"]
    for label, seconds, sample in samples:
        rows.append(
            f"{label:<14} {seconds:>8.2f} {sample.user_ms:>9.1f} {sample.system_ms:>10.1f} "
            f"{sample.total_ms:>9.1f} {sample.percent:>8.2f}"
        )
    if len(samples) > 1:
        rows.append(
            f"{'median':<14} {_median_cell([seconds for _, seconds, _ in samples], 2):>8} "
            f"{_median_cell([sample.user_ms for _, _, sample in samples]):>9} "
            f"{_median_cell([sample.system_ms for _, _, sample in samples]):>10} "
            f"{_median_cell([sample.total_ms for _, _, sample in samples]):>9} "
            f"{_median_cell([sample.percent for _, _, sample in samples], 2):>8}"
        )
    return "\n".join(rows)


def main(argv: list[str]) -> int:
    if not argv:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <state-directory> [<another> ...]")
    directories = [pathlib.Path(argument) for argument in argv]
    print(report([(directory.name, elapsed_of(directory), sample_of(directory)) for directory in directories]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
