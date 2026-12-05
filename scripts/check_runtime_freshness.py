#!/usr/bin/env python3
"""Whether every start left a Space's `run/` fresh: no entry older than the start that follows it.

The runtime-growth driver writes one `cycle-<n>/` per start, holding `START-EPOCH <epoch>` (the
device clock read just before Run was tapped) and `cell.txt`, whose `RUNTIME-OLDEST` and
`RUNTIME-NEWEST` lines name the oldest and the newest entry in `/run`. A start that emptied the
directory leaves every entry stamped at or after that epoch. An entry older than it survived the
clear, which is the defect this check exists for: a killed server's `kernel-<uuid>-ipc-<n>` sockets
outlived every start although `SpaceDirs.clearRuntime()` reported it had removed them.

    python3 scripts/check_runtime_freshness.py <runtime-growth-out>

Exits 0 when every cycle is fresh, 1 when an entry is older than its start, and 2 on a reading it
cannot use. A gate over the readings, not a measurement: the numbers stay in read_runtime_growth.py.

Tests in check_runtime_freshness_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys

_START = "START-EPOCH "
_OLDEST = "RUNTIME-OLDEST "
_NEWEST = "RUNTIME-NEWEST "


@dataclasses.dataclass(frozen=True)
class EntryStamp:
    """One entry of `run/`: the epoch it was last written, and its name."""

    epoch: int
    name: str


@dataclasses.dataclass(frozen=True)
class CycleFreshness:
    """One start: when it was asked for, and the oldest and newest entry it left behind."""

    label: str
    started_at: int
    oldest: EntryStamp
    newest: EntryStamp

    @property
    def stale(self) -> bool:
        """Whether an entry survived the start that should have cleared it."""
        return self.oldest.epoch < self.started_at


def _required(directory: pathlib.Path, name: str) -> str:
    path = directory / name
    if not path.is_file():
        raise ValueError(f"no {name} in {directory}; expected a measured cycle to hold {name}")
    text = path.read_text(encoding="utf-8")
    if not text.strip():
        raise ValueError(f"{path} is empty; expected the driver's reading in it")
    return text


def _line(text: str, prefix: str, source: str) -> str:
    line = next((candidate for candidate in text.splitlines() if candidate.startswith(prefix)), None)
    if line is None:
        raise ValueError(f"no line starts with {prefix!r} in {source}; expected '{prefix}<epoch> [<name>]'")
    return line


def _epoch(line: str, prefix: str) -> int:
    value = line[len(prefix) :].strip()
    if not value.isdigit():
        raise ValueError(f"line {line!r} has no epoch; expected {prefix!r} followed by a whole number")
    return int(value)


def _stamp(line: str, prefix: str, source: str) -> EntryStamp:
    epoch, _, name = line[len(prefix) :].strip().partition(" ")
    if not epoch.isdigit() or not name.strip():
        raise ValueError(f"line {line!r} in {source} has no epoch and name; expected '{prefix}<epoch> <name>'")
    return EntryStamp(epoch=int(epoch), name=name.strip())


def freshness_of(directory: pathlib.Path) -> CycleFreshness:
    """One `cycle-<n>/` directory as its start and the two stamps the cell printed.

    ```
    freshness_of(pathlib.Path("cycle-1")).stale  # -> False
    ```
    """
    start_file = directory / "START-EPOCH"
    started_at = _epoch(_line(_required(directory, "START-EPOCH"), _START, str(start_file)), _START)
    cell_file = directory / "cell.txt"
    cell = _required(directory, "cell.txt")
    oldest = _stamp(_line(cell, _OLDEST, str(cell_file)), _OLDEST, str(cell_file))
    newest = _stamp(_line(cell, _NEWEST, str(cell_file)), _NEWEST, str(cell_file))
    if oldest.epoch > newest.epoch:
        raise ValueError(
            f"{cell_file}: the oldest entry {oldest.epoch} is newer than the newest {newest.epoch}; "
            "expected the cell's two stamps to bracket run/"
        )
    return CycleFreshness(label=directory.name, started_at=started_at, oldest=oldest, newest=newest)


def cycles_of(root: pathlib.Path) -> list[CycleFreshness]:
    """Every `cycle-<n>` directory under [root], in the driver's own order."""
    directories = sorted((path for path in root.glob("cycle-*") if path.is_dir()), key=lambda path: path.name)
    if not directories:
        raise ValueError(f"no cycle-* directory under {root}; expected one directory per start")
    return [freshness_of(directory) for directory in directories]


def report(cycles: list[CycleFreshness]) -> str:
    """One line per start: when it began, the oldest and newest stamps, and whether it is fresh.

    ```
    print(report(cycles_of(pathlib.Path("runtime-growth"))))
    ```
    """
    lines = []
    for cycle in cycles:
        age = cycle.started_at - cycle.oldest.epoch
        verdict = "stale" if cycle.stale else "fresh"
        lines.append(
            f"{cycle.label}: start={cycle.started_at} oldest={cycle.oldest.name}@{cycle.oldest.epoch} "
            f"newest={cycle.newest.name}@{cycle.newest.epoch} older-than-start={age}s {verdict}"
        )
    return "\n".join(lines)


def main(arguments: list[str]) -> int:
    """The check's verdict: 0 fresh, 1 stale, 2 a reading it cannot use."""
    if len(arguments) != 1:
        print("usage: check_runtime_freshness.py <runtime-growth-out>", file=sys.stderr)
        return 2
    try:
        cycles = cycles_of(pathlib.Path(arguments[0]))
    except ValueError as error:
        print(error, file=sys.stderr)
        return 2
    print(report(cycles))
    stale = [cycle for cycle in cycles if cycle.stale]
    for cycle in stale:
        print(
            f"{cycle.label}: '{cycle.oldest.name}' is {cycle.started_at - cycle.oldest.epoch} s older than the start; "
            "expected the clear to remove every entry written before it",
            file=sys.stderr,
        )
    return 1 if stale else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
