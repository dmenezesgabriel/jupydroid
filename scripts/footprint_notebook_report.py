#!/usr/bin/env python3
"""A notebook journey in one table: memory, frames and CPU for each state across its cycles.

The three platform readings live in separate files because they come from separate commands;
this composes them once so a notebook path reads as one table instead of three. It reads the
cycle directories `scripts/footprint-notebook-driver.sh` writes — `cycle-<n>/<state>/` holding
`meminfo.txt`, `gfxinfo.txt`, the two `/proc/<pid>/stat` snapshots and their interval — and never
talks to a device itself.

**A measurement, not a gate.** It reports each state's median and exits 0.

    python3 scripts/footprint_notebook_report.py notebook-<device>-<label>

Tests in footprint_notebook_report_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys
from statistics import median

from read_app_cpu import CpuSample, elapsed_of, sample_of
from read_app_memory import AppMemory, memory_of
from read_gfxinfo import FrameStatistics, frames_of


@dataclasses.dataclass(frozen=True)
class StateMeasurement:
    """One state of one cycle: what the process held, drew and spent."""

    label: str
    memory: AppMemory
    frames: FrameStatistics
    elapsed_seconds: float
    cpu: CpuSample


def _required(state_dir: pathlib.Path, name: str) -> str:
    path = state_dir / name
    if not path.is_file():
        raise ValueError(f"no {name} in {state_dir}; expected a measured state directory to hold {name}")
    return path.read_text(encoding="utf-8")


def state_of(state_dir: pathlib.Path) -> StateMeasurement:
    """One state directory's memory, frames and CPU.

    ```
    state_of(pathlib.Path("cycle-1/02-scroll")).frames.p99_ms  # -> 40
    ```
    """
    return StateMeasurement(
        label=state_dir.name,
        memory=memory_of(_required(state_dir, "meminfo.txt")),
        frames=frames_of(_required(state_dir, "gfxinfo.txt")),
        elapsed_seconds=elapsed_of(state_dir),
        cpu=sample_of(state_dir),
    )


def _cycle_directories(root: pathlib.Path) -> list[pathlib.Path]:
    cycles = sorted((path for path in root.glob("cycle-*") if path.is_dir()), key=lambda path: path.name)
    if not cycles:
        raise ValueError(f"no cycle-* directory under {root}; expected one directory per journey cycle")
    return cycles


def _states_of(cycles: list[pathlib.Path]) -> list[str]:
    """Every state any cycle measured, in the driver's own `<number>-<name>` order."""
    return sorted(
        {state.name for cycle in cycles for state in cycle.iterdir() if state.is_dir()},
        key=lambda name: name,
    )


def _median_int(values: list[int]) -> str:
    middle = median(values)
    return f"{middle:.0f}" if middle == int(middle) else f"{middle:.1f}"


def _median_float(values: list[float], decimals: int = 1) -> str:
    return f"{median(values):.{decimals}f}"


def _frame_cells(readings: list[StateMeasurement]) -> tuple[str, str, str, str, str]:
    """Frames, janky share and the three percentiles; `n/a` past them when nothing was drawn.

    A process that rendered no frame still prints percentile lines - the platform's 4950 ms
    placeholder - and a table that repeated them would read as a five-second frame nobody drew.
    """
    frames = median([reading.frames.frames for reading in readings])
    if frames == 0:
        return "0", "n/a", "n/a", "n/a", "n/a"
    return (
        _median_int([reading.frames.frames for reading in readings]),
        _median_float([reading.frames.janky_percent for reading in readings], 2),
        _median_int([reading.frames.p50_ms for reading in readings]),
        _median_int([reading.frames.p90_ms for reading in readings]),
        _median_int([reading.frames.p99_ms for reading in readings]),
    )


def _row(state: str, readings: list[StateMeasurement]) -> str:
    frames, janky, p50, p90, p99 = _frame_cells(readings)
    return (
        f"{state:<14} {_median_int([reading.memory.pss_kb for reading in readings]):>8} "
        f"{_median_int([reading.memory.rss_kb for reading in readings]):>8} "
        f"{_median_int([reading.memory.objects.views for reading in readings]):>6} "
        f"{_median_int([reading.memory.objects.app_contexts for reading in readings]):>5} "
        f"{frames:>7} {janky:>7} {p50:>6} {p90:>6} {p99:>6} "
        f"{_median_float([reading.cpu.total_ms for reading in readings]):>8} "
        f"{_median_float([reading.cpu.percent for reading in readings], 2):>6}"
    )


def report(root: pathlib.Path) -> str:
    """One row per state, each cell the median across every cycle that measured it."""
    cycles = _cycle_directories(root)
    states = _states_of(cycles)
    if not states:
        raise ValueError(f"no state directory in {cycles[0]}; expected '<number>-<state>' directories")
    rows = [
        f"{'state':<14} {'pss_kb':>8} {'rss_kb':>8} {'views':>6} {'ctx':>5} {'frames':>7} "
        f"{'janky%':>7} {'p50_ms':>6} {'p90_ms':>6} {'p99_ms':>6} {'cpu_ms':>8} {'cpu%':>6}"
    ]
    for state in states:
        readings = [state_of(cycle / state) for cycle in cycles if (cycle / state).is_dir()]
        rows.append(_row(state, readings))
    return "\n".join(rows)


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <driver-output-directory>")
    print(report(pathlib.Path(argv[0])))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
