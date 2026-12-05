#!/usr/bin/env python3
"""What an app occupies on the device, read out of `dumpsys diskstats`.

The platform prints four parallel arrays — `Package Names`, `App Sizes`, `App Data Sizes` and
`Cache Sizes` — one entry per package, so the app's APK, its data and its cache are a lookup by
name, not a directory walk. That works on a production build with no root, where `run-as` and a
`du` of `/data/data` do not.

**A measurement, not a gate.** It reports the three sizes and exits 0.

    adb shell dumpsys diskstats > run-1/diskstats.txt
    python3 scripts/read_app_storage.py run-1/diskstats.txt run-2/diskstats.txt

Tests in read_app_storage_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import re
import sys

PACKAGE = "com.jupydroid.app"
_MB = 1_000_000


class StorageUnavailable(ValueError):
    """The device's `dumpsys diskstats` reports totals without the per-package arrays (the emulator's)."""


@dataclasses.dataclass(frozen=True)
class AppStorage:
    """One package's place in `dumpsys diskstats`, in bytes."""

    package: str
    app_bytes: int
    data_bytes: int
    cache_bytes: int

    @property
    def total_bytes(self) -> int:
        """The three sizes added: what the package occupies before shared storage is counted elsewhere."""
        return self.app_bytes + self.data_bytes + self.cache_bytes

    @property
    def app_mb(self) -> float:
        return self.app_bytes / _MB

    @property
    def data_mb(self) -> float:
        return self.data_bytes / _MB

    @property
    def cache_mb(self) -> float:
        return self.cache_bytes / _MB

    @property
    def total_mb(self) -> float:
        return self.total_bytes / _MB


def _entries(text: str, name: str) -> list[str]:
    """The entries of `name: [...]`, unquoted; a missing array fails rather than reading as empty."""
    found = re.search(rf"^{re.escape(name)}: \[(.*?)\]$", text, re.MULTILINE)
    if found is None:
        raise ValueError(
            f"no {name} in the dumpsys diskstats output; expected '{name}: [<entries>]'; got {text[:200]!r}"
        )
    body = found.group(1).strip()
    return [] if not body else [entry.strip().strip('"') for entry in body.split(",")]


def _sizes_of(text: str, name: str, expected: int) -> list[int]:
    entries = _entries(text, name)
    if len(entries) != expected:
        raise ValueError(f"{name} has {len(entries)} entries; expected {expected}, one per package in 'Package Names'")
    return [int(entry) for entry in entries]


def storage_of(output: str, package: str = PACKAGE) -> AppStorage:
    """The reading for [package] in one `dumpsys diskstats` output.

    ```
    storage_of(open("run-1/diskstats.txt").read()).data_bytes  # -> 2129649664
    ```
    """
    try:
        names = _entries(output, "Package Names")
    except ValueError as error:
        raise StorageUnavailable(str(error)) from error
    if package not in names:
        raise ValueError(
            f"package {package!r} is not among diskstats' {len(names)} packages; expected its name in 'Package Names'"
        )
    index = names.index(package)
    return AppStorage(
        package=package,
        app_bytes=_sizes_of(output, "App Sizes", len(names))[index],
        data_bytes=_sizes_of(output, "App Data Sizes", len(names))[index],
        cache_bytes=_sizes_of(output, "Cache Sizes", len(names))[index],
    )


def report(runs: list[tuple[str, AppStorage]]) -> str:
    """A table of one reading per run, in decimal megabytes beside the byte counts."""
    rows = [f"{'run':<12} {'app MB':>9} {'data MB':>10} {'cache MB':>10} {'total MB':>10}"]
    for label, storage in runs:
        rows.append(
            f"{label:<12} {storage.app_mb:>9.1f} {storage.data_mb:>10.1f} "
            f"{storage.cache_mb:>10.1f} {storage.total_mb:>10.1f}"
        )
    return "\n".join(rows)


def _label_of(path: pathlib.Path) -> str:
    return path.parent.name or path.stem


def main(argv: list[str]) -> int:
    if not argv:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <diskstats.txt> [<another> ...]")
    paths = [pathlib.Path(argument) for argument in argv]
    print(report([(_label_of(path), storage_of(path.read_text(encoding="utf-8"))) for path in paths]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
