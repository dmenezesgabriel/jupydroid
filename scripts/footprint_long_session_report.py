#!/usr/bin/env python3
"""A long session in one table: memory, objects and the tab count for each state across its cycles.

The reading a cycle answers is not a median - a state that grows from one cycle to the next is the
finding, and a median hides it. So each cell is the whole series (`90000/91000/92000`), beside the
growth from the first measured cycle to the last, and the round trip from the cycle's baseline to
its last state is printed under it.

It reads the cycle directories `scripts/footprint-long-session-driver.sh` writes -
`cycle-<n>/<state>/` holding `meminfo.txt`, `tabs.txt` when a tab strip was on screen, and
`cycle-<n>/baseline.txt` naming the state the cycle's round trip starts from. `tabs.txt` holds the
tab labels the strip's accessibility tree carries, so it is the tabs **on screen**: a strip that
overflows does not put the tabs scrolled off it in the dump, and the ten opens and closes are what
count the tabs. It never talks to a device itself.

**A measurement, not a gate.** It reports what it read and exits 0.

    python3 scripts/footprint_long_session_report.py long-session-<device>-<label>

Tests in footprint_long_session_report_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys
from collections.abc import Callable

from read_app_memory import AppMemory, memory_of


@dataclasses.dataclass(frozen=True)
class StateMeasurement:
    """One state of one cycle: what the process held and how many tabs were on screen."""

    label: str
    memory: AppMemory
    tabs: int | None


@dataclasses.dataclass(frozen=True)
class CycleReading:
    """One cycle: its states by name, and the state its round trip starts from."""

    label: str
    states: dict[str, StateMeasurement]
    baseline: str


def _required(directory: pathlib.Path, name: str) -> str:
    path = directory / name
    if not path.is_file():
        raise ValueError(f"no {name} in {directory}; expected a measured state directory to hold {name}")
    return path.read_text(encoding="utf-8")


def _tabs_of(directory: pathlib.Path) -> int | None:
    path = directory / "tabs.txt"
    if not path.is_file():
        return None
    return sum(1 for line in path.read_text(encoding="utf-8").splitlines() if line.strip())


def state_of(state_dir: pathlib.Path) -> StateMeasurement:
    """One state directory's memory and tab count.

    ```
    state_of(pathlib.Path("cycle-1/03-open-01")).tabs  # -> 1
    ```
    """
    return StateMeasurement(
        label=state_dir.name,
        memory=memory_of(_required(state_dir, "meminfo.txt")),
        tabs=_tabs_of(state_dir),
    )


def _state_directories(cycle: pathlib.Path) -> list[pathlib.Path]:
    return sorted(
        (path for path in cycle.iterdir() if path.is_dir() and not path.name.startswith(".")),
        key=lambda path: path.name,
    )


def cycle_of(cycle_dir: pathlib.Path) -> CycleReading:
    """One cycle's states and the baseline its round trip starts from.

    ```
    cycle_of(pathlib.Path("cycle-1")).baseline  # -> "02-workspace"
    ```
    """
    baseline = _required(cycle_dir, "baseline.txt").strip()
    if not baseline:
        raise ValueError(
            f"empty baseline.txt in {cycle_dir}; expected the name of the state the cycle is measured from"
        )
    return CycleReading(
        label=cycle_dir.name,
        states={state.name: state_of(state) for state in _state_directories(cycle_dir)},
        baseline=baseline,
    )


def _cycle_directories(root: pathlib.Path) -> list[pathlib.Path]:
    cycles = sorted((path for path in root.glob("cycle-*") if path.is_dir()), key=lambda path: path.name)
    if not cycles:
        raise ValueError(f"no cycle-* directory under {root}; expected one directory per journey cycle")
    return cycles


def _states_of(cycles: list[CycleReading]) -> list[str]:
    """Every state any cycle measured, in the driver's own `<number>-<name>` order."""
    return sorted({state for cycle in cycles for state in cycle.states})


def _cell(value: int | None) -> str:
    return "-" if value is None else str(value)


def _series(cycles: list[CycleReading], state: str, pick: Callable[[StateMeasurement], int | None]) -> str:
    cells = []
    for cycle in cycles:
        reading = cycle.states.get(state)
        cells.append("-" if reading is None else _cell(pick(reading)))
    return "/".join(cells)


def _growth(cycles: list[CycleReading], state: str, pick: Callable[[StateMeasurement], int | None]) -> str:
    values = [value for cycle in cycles if state in cycle.states and (value := pick(cycle.states[state])) is not None]
    if len(values) < 2:
        return "n/a"
    return f"{values[-1] - values[0]:+d}"


def _memory_row(cycles: list[CycleReading], state: str) -> str:
    return (
        f"{state:<20} {_series(cycles, state, lambda reading: reading.tabs):<11} "
        f"{_series(cycles, state, lambda reading: reading.memory.pss_kb):<24} "
        f"{_growth(cycles, state, lambda reading: reading.memory.pss_kb):>7} "
        f"{_series(cycles, state, lambda reading: reading.memory.rss_kb):<24} "
        f"{_growth(cycles, state, lambda reading: reading.memory.rss_kb):>7}"
    )


def _object_row(cycles: list[CycleReading], state: str) -> str:
    return (
        f"{state:<20} {_series(cycles, state, lambda reading: reading.memory.objects.views):<12} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.view_roots):<9} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.activities):<9} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.app_contexts):<11} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.local_binders):<11} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.proxy_binders):<11} "
        f"{_series(cycles, state, lambda reading: reading.memory.objects.web_views)}"
    )


def _round_trip(cycle: CycleReading) -> str:
    baseline = cycle.states.get(cycle.baseline)
    if baseline is None:
        raise ValueError(
            f"cycle {cycle.label} names baseline {cycle.baseline!r}; expected one of {sorted(cycle.states)}"
        )
    last = cycle.states[max(cycle.states)]
    return (
        f"{cycle.label:<10} {cycle.baseline} -> {last.label}   "
        f"pss {baseline.memory.pss_kb} -> {last.memory.pss_kb} ({last.memory.pss_kb - baseline.memory.pss_kb:+d})   "
        f"tabs {_cell(baseline.tabs)} -> {_cell(last.tabs)}"
    )


def report(root: pathlib.Path) -> str:
    """One row per state, each cell the series across every cycle that measured it."""
    cycles = [cycle_of(directory) for directory in _cycle_directories(root)]
    states = _states_of(cycles)
    if not states:
        raise ValueError(f"no state directory under {cycles[0]}; expected '<number>-<state>' directories")
    rows = [
        f"{'state':<20} {'tabs_seen':<11} {'pss_kb':<24} {'d_pss':>7} {'rss_kb':<24} {'d_rss':>7}",
        *(_memory_row(cycles, state) for state in states),
        "",
        f"{'state':<20} {'views':<12} {'vroots':<9} {'acts':<9} "
        f"{'contexts':<11} {'binder_l':<11} {'binder_p':<11} web_views",
        *(_object_row(cycles, state) for state in states),
        "",
        "round trip, baseline -> last state (pss kB, tabs):",
        *(_round_trip(cycle) for cycle in cycles),
    ]
    return "\n".join(rows)


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <driver-output-directory>")
    print(report(pathlib.Path(argv[0])))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
