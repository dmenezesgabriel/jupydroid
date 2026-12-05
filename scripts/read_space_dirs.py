#!/usr/bin/env python3
"""What a Space's own directories occupy, from the `du` a notebook cell printed.

The installed release is not debuggable, so the Space's tree is read from inside it: a notebook cell
runs `du -sk` over every top-level directory and prints the count, the readings and an end marker.
This parses those readings, labels the directories the app provisions apart from the extracted image,
and - when a `dumpsys diskstats` capture is given - puts the app's data/cache split beside the tree.

**A measurement, not a gate.** It prints the table and exits 0.

The tree is `du -sk`'s allocated KiB; the platform figure is `dumpsys diskstats`'s. They measure
different things and the platform's figure can lag, so their difference is printed rather than one
standing for the other.

    python3 scripts/read_space_dirs.py space-dirs.txt --diskstats diskstats.txt

Tests in read_space_dirs_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import pathlib
import re
import sys

from read_app_storage import AppStorage, StorageUnavailable, storage_of

_KIB = 1024
_MB = 1_000_000
_START = "SPACE-DIRS "
_END = "SPACE-DIRS-END"
_READING = re.compile(r"^(\d+)\s+(/\S.*)$")

# What SpaceDirs.kt provisions under the Space's own root; everything else is the extracted image.
SPACE_PATHS = frozenset(
    {
        "/home/jupydroid",
        "/pkgs",
        "/pkgs-gnu",
        "/run",
        "/server-logs",
        "/tmp",
        "/gnu-bin",
        "/dev-shm",
    }
)


@dataclasses.dataclass(frozen=True)
class SpaceDir:
    """One top-level directory of a Space, as `du -sk` reported it."""

    path: str
    kib: int

    @property
    def bytes(self) -> int:
        return self.kib * _KIB

    @property
    def mb(self) -> float:
        return self.bytes / _MB


def group_of(path: str) -> str:
    """`space` for a directory the app provisions, `image` for the rest of the extracted root.

    ```
    group_of("/pkgs")  # -> "space"
    group_of("/usr")   # -> "image"
    ```
    """
    return "space" if path in SPACE_PATHS else "image"


def _start(text: str) -> tuple[int, int]:
    """Where the readings begin and how many the cell announced."""
    for index, line in enumerate(text.splitlines()):
        if not line.startswith(_START):
            continue
        count = line[len(_START) :].strip()
        if not count.isdigit():
            raise ValueError(f"the start line {line!r} has no count; expected '{_START}<n>'")
        return index + 1, int(count)
    raise ValueError(f"no line starts with {_START!r} in the cell output; expected '{_START}<n>' and {_END!r}")


def _reading(line: str) -> SpaceDir:
    found = _READING.match(line)
    if found is None:
        raise ValueError(f"line {line!r} is not a du reading; expected '<KiB>\\t/<path>' or {_END!r}")
    return SpaceDir(found.group(2).rstrip("/"), int(found.group(1)))


def dirs_of(text: str) -> tuple[SpaceDir, ...]:
    """Every directory reading between the markers, largest first; a cut output fails.

    ```
    dirs_of("SPACE-DIRS 1\\n488123\\t/usr\\nSPACE-DIRS-END\\n")[0].path  # -> "/usr"
    ```
    """
    start, expected = _start(text)
    readings: list[SpaceDir] = []
    for line in text.splitlines()[start:]:
        if line == _END:
            break
        if line.strip():
            readings.append(_reading(line))
    else:
        raise ValueError(f"no {_END!r} line after {len(readings)} du readings; expected the cell's end marker")
    if len(readings) != expected:
        raise ValueError(
            f"read {len(readings)} directories but the cell announced {expected}; "
            "expected one du line per path (an output longer than 30 lines is cut)"
        )
    return tuple(sorted(readings, key=lambda entry: (-entry.kib, entry.path)))


def _share(part: int, total: int) -> str:
    return f"{100.0 * part / total:.1f}%" if total else "0.0%"


def _row(entry: SpaceDir, total: int) -> str:
    return (
        f"{group_of(entry.path):<7} {entry.path:<28} {entry.kib:>12} {entry.mb:>10.1f} {_share(entry.bytes, total):>8}"
    )


def _subtotal_row(group: str, dirs: tuple[SpaceDir, ...], total: int) -> str:
    members = [entry for entry in dirs if group_of(entry.path) == group]
    kib = sum(entry.kib for entry in members)
    return f"{group:<7} {'subtotal':<28} {kib:>12} {kib * _KIB / _MB:>10.1f} {_share(kib * _KIB, total):>8}"


def _storage_line(storage: AppStorage | None, tree_bytes: int) -> str:
    if storage is None:
        return "app storage: n/a (dumpsys diskstats reports no per-package arrays)"
    difference = storage.data_bytes - tree_bytes
    return (
        f"app storage: apk {storage.app_mb:.1f} MB, data {storage.data_mb:.1f} MB, "
        f"cache {storage.cache_mb:.1f} MB\n"
        f"tree {tree_bytes / _MB:.1f} MB from du; platform app data {storage.data_mb:.1f} MB; "
        f"platform - tree = {difference / _MB:.1f} MB"
    )


def report(dirs: tuple[SpaceDir, ...], storage: AppStorage | None = None, source: str = "") -> str:
    """The directory table, its two subtotals and the app split beside them."""
    total = sum(entry.bytes for entry in dirs)
    rows = [f"reading: {source}"] if source else []
    rows.append(f"{'group':<7} {'path':<28} {'KiB':>12} {'MB':>10} {'share':>8}")
    rows.extend(_row(entry, total) for entry in dirs)
    rows.append(_subtotal_row("space", dirs, total))
    rows.append(_subtotal_row("image", dirs, total))
    rows.append(f"{'total':<7} {'':<28} {total // _KIB:>12} {total / _MB:>10.1f} {_share(total, total):>8}")
    rows.append(_storage_line(storage, total))
    return "\n".join(rows)


def _storage_from(path: pathlib.Path | None) -> AppStorage | None:
    if path is None:
        return None
    try:
        return storage_of(path.read_text(encoding="utf-8"))
    except StorageUnavailable:
        return None


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("space_dirs", type=pathlib.Path, help="the cell's printed directory readings")
    parser.add_argument("--diskstats", type=pathlib.Path, default=None, help="a dumpsys diskstats capture")
    arguments = parser.parse_args(argv)
    dirs = dirs_of(arguments.space_dirs.read_text(encoding="utf-8"))
    print(report(dirs, _storage_from(arguments.diskstats), source=str(arguments.space_dirs)))
    return 0


if __name__ == "__main__":
    sys.exit(main())
