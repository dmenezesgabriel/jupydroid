#!/usr/bin/env python3
"""The Space's writable directories across its runtime cycles, one series per path and per file kind.

A runtime cycle's notebook cell prints `du -sk` over the Space's writable directories, the number
of entries `run/` holds and how many of them are kernel IPC sockets, server files or other files.
Each cycle directory `scripts/footprint-runtime-growth-driver.sh` writes holds that cell's output
(`cell.txt`) and how the cycle ended (`ended.txt`: the Space's own Stop, or a force-stop that
killed the server). The reading is the whole series - a directory or file kind that grows from one
cycle to the next is the finding, and a median would hide it - beside the growth from the first
measured cycle to the last.

**A measurement, not a gate.** It reports what it read and exits 0.

    python3 scripts/read_runtime_growth.py runtime-growth-<device>-<label>

Tests in read_runtime_growth_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys

from read_space_dirs import SpaceDir, dirs_of

_FILES_START = "RUNTIME-FILES "
_KINDS_START = "RUNTIME-KINDS "
_KIND = "RUNTIME-KIND "
_FILES_END = "RUNTIME-FILES-END"


@dataclasses.dataclass(frozen=True)
class FileBlock:
    """What `run/` held: every entry, split by the three kinds the cell counts."""

    total: int
    kinds: tuple[tuple[str, int], ...]


@dataclasses.dataclass(frozen=True)
class CycleReading:
    """One cycle: the du readings, the `run/` files and how it ended."""

    label: str
    dirs: tuple[SpaceDir, ...]
    files: FileBlock
    ended: str


def _count(line: str, prefix: str) -> int:
    if not line.startswith(prefix):
        raise ValueError(f"expected a line starting {prefix!r}, got {line!r}")
    value = line[len(prefix) :].strip()
    if not value.isdigit():
        raise ValueError(f"line {line!r} has no count; expected {prefix!r} followed by a whole number")
    return int(value)


def files_of(text: str) -> FileBlock:
    """The `run/` total and its per-kind counts, after the announced kinds and end marker.

    ```
    files_of("RUNTIME-FILES 6\\nRUNTIME-KINDS 1\\nRUNTIME-KIND kernel-ipc 6\\nRUNTIME-FILES-END\\n").total  # -> 6
    ```
    """
    lines = text.splitlines()
    start = next((index for index, line in enumerate(lines) if line.startswith(_FILES_START)), None)
    if start is None:
        raise ValueError(f"no line starts with {_FILES_START!r} in the cell output; expected '{_FILES_START}<n>'")
    total = _count(lines[start], _FILES_START)
    kinds_index = next(
        (index for index, line in enumerate(lines[start + 1 :], start + 1) if line.startswith(_KINDS_START)), None
    )
    if kinds_index is None:
        raise ValueError(f"no line starts with {_KINDS_START!r} after {_FILES_START!r}; expected '{_KINDS_START}<n>'")
    announced = _count(lines[kinds_index], _KINDS_START)
    counts: dict[str, int] = {}
    for line in lines[kinds_index + 1 :]:
        if line == _FILES_END:
            break
        if line.startswith(_KIND):
            kind, _, count = line[len(_KIND) :].strip().partition(" ")
            if not kind or not count.isdigit():
                raise ValueError(f"line {line!r} has no kind and count; expected '{_KIND}<kind> <n>'")
            counts[kind] = int(count)
    else:
        raise ValueError(
            f"no {_FILES_END!r} after {len(counts)} kinds; expected one RUNTIME-KIND line per kind and the end marker"
        )
    if len(counts) != announced:
        raise ValueError(
            f"read {len(counts)} kinds but the cell announced {announced}; expected one RUNTIME-KIND line each"
        )
    if sum(counts.values()) != total:
        raise ValueError(
            f"the kinds sum to {sum(counts.values())} but the cell counted {total} entries; "
            "expected the kinds to add up to the total (an output longer than 30 lines is cut)"
        )
    return FileBlock(total=total, kinds=tuple(sorted(counts.items())))


def _required(directory: pathlib.Path, name: str) -> str:
    path = directory / name
    if not path.is_file():
        raise ValueError(f"no {name} in {directory}; expected a measured cycle to hold {name}")
    return path.read_text(encoding="utf-8")


def cycle_of(directory: pathlib.Path) -> CycleReading:
    """One `cycle-<n>/` directory as its directory readings, `run/` files and ending."""
    text = _required(directory, "cell.txt")
    ended = _required(directory, "ended.txt").strip()
    if not ended:
        raise ValueError(f"ended.txt in {directory} is empty; expected 'stop' or 'force-stop'")
    return CycleReading(label=directory.name, dirs=dirs_of(text), files=files_of(text), ended=ended)


def cycles_of(root: pathlib.Path) -> list[CycleReading]:
    """Every `cycle-<n>` directory under [root], in name order."""
    directories = sorted((path for path in root.glob("cycle-*") if path.is_dir()), key=lambda path: path.name)
    if not directories:
        raise ValueError(f"no cycle-* directory under {root}; expected one directory per measured cycle")
    return [cycle_of(directory) for directory in directories]


def _series(values: list[int | None]) -> str:
    return "/".join("-" if value is None else str(value) for value in values)


def _growth(values: list[int | None]) -> str:
    measured = [value for value in values if value is not None]
    if len(measured) < 2:
        return "n/a"
    return f"{measured[-1] - measured[0]:+d}"


def _path_values(cycles: list[CycleReading], path: str) -> list[int | None]:
    return [next((entry.kib for entry in cycle.dirs if entry.path == path), None) for cycle in cycles]


def _row(label: str, values: list[int | None]) -> str:
    return f"{label:<20} {_series(values):<12} {_growth(values):>7}"


def _path_rows(cycles: list[CycleReading]) -> list[str]:
    paths = sorted({entry.path for cycle in cycles for entry in cycle.dirs})
    return [_row(path, _path_values(cycles, path)) for path in paths]


def _files_row(cycles: list[CycleReading]) -> str:
    return _row("run/ files", [cycle.files.total for cycle in cycles])


def _file_lines(cycles: list[CycleReading]) -> list[str]:
    rows = [""]
    for cycle in cycles:
        kinds = ", ".join(f"{count} {kind}" for kind, count in cycle.files.kinds) or "empty"
        rows.append(f"{cycle.label} {cycle.ended}, run/ {cycle.files.total} files: {kinds}")
    return rows


def report(cycles: list[CycleReading], source: str = "") -> str:
    """One row per path and for the run/ total, each cell the series across the cycles."""
    header = [f"reading: {source}"] if source else []
    header.append("ended: " + ", ".join(f"{cycle.label} {cycle.ended}" for cycle in cycles))
    table = ["path                 series (KiB)   growth", *_path_rows(cycles), _files_row(cycles)]
    return "\n".join(header + table + _file_lines(cycles))


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <driver-output-directory>")
    root = pathlib.Path(arguments[0])
    print(report(cycles_of(root), source=str(root)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
