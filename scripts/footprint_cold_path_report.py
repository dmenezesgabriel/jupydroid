#!/usr/bin/env python3
"""The cold path in one table: launch time, memory and storage for each run of a driver.

The three platform readings live in separate files because they come from separate commands;
this composes them once so a cold path reads as one table instead of three. It reads the run
directories `scripts/footprint-cold-path-driver.sh` writes — `run-<n>/am-start.txt`,
`meminfo.txt`, `diskstats.txt` and, when the driver found it, `apk-bytes.txt` — and never talks to
a device itself.

**A measurement, not a gate.** It reports the runs and their median and exits 0.

    python3 scripts/footprint_cold_path_report.py cold-path-<device>-<label>

Tests in footprint_cold_path_report_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import sys
from statistics import median

from read_am_start import Launch, launch_of
from read_app_memory import AppMemory, memory_of
from read_app_storage import AppStorage, StorageUnavailable, storage_of

_MB = 1_000_000


@dataclasses.dataclass(frozen=True)
class RunMeasurement:
    """One run's launch, memory, storage and installed APK size."""

    label: str
    launch: Launch
    memory: AppMemory
    storage: AppStorage | None
    apk_bytes: int | None


def _required(run_dir: pathlib.Path, name: str) -> str:
    path = run_dir / name
    if not path.is_file():
        raise ValueError(f"no {name} in {run_dir}; expected a cold-path run to hold {name}")
    return path.read_text(encoding="utf-8")


def _apk_bytes(run_dir: pathlib.Path) -> int | None:
    path = run_dir / "apk-bytes.txt"
    if not path.is_file():
        return None
    return int(path.read_text(encoding="utf-8").strip())


def _storage_of(run_dir: pathlib.Path) -> AppStorage | None:
    """The run's storage, or None where the platform reports totals without a package entry."""
    try:
        return storage_of(_required(run_dir, "diskstats.txt"))
    except StorageUnavailable:
        return None


def run_of(run_dir: pathlib.Path) -> RunMeasurement:
    """One run directory's three readings and its installed APK size.

    ```
    run_of(pathlib.Path("cold-path-tablet-r1/run-1")).launch.total_ms  # -> 701
    ```
    """
    return RunMeasurement(
        label=run_dir.name,
        launch=launch_of(_required(run_dir, "am-start.txt")),
        memory=memory_of(_required(run_dir, "meminfo.txt")),
        storage=_storage_of(run_dir),
        apk_bytes=_apk_bytes(run_dir),
    )


def _apk_cell(measured: RunMeasurement) -> str:
    return "n/a" if measured.apk_bytes is None else f"{measured.apk_bytes / _MB:.1f}"


def _data_cell(measured: RunMeasurement) -> str:
    return "n/a" if measured.storage is None else f"{measured.storage.data_mb:.1f}"


def report(root: pathlib.Path) -> str:
    """Every `run-<n>` under [root], in name order, then the median of the launch time and PSS."""
    run_dirs = sorted((path for path in root.glob("run-*") if path.is_dir()), key=lambda path: path.name)
    if not run_dirs:
        raise ValueError(f"no run-* directory under {root}; expected one directory per launch")
    runs = [run_of(run_dir) for run_dir in run_dirs]
    rows = [
        f"{'run':<12} {'state':<6} {'total_ms':>8} {'pss_kb':>8} {'rss_kb':>9} "
        f"{'data MB':>9} {'apk MB':>7} {'activities':>10} {'views':>6} {'contexts':>9} {'webviews':>9}"
    ]
    for measured in runs:
        objects = measured.memory.objects
        rows.append(
            f"{measured.label:<12} {measured.launch.state:<6} {measured.launch.total_ms:>8} "
            f"{measured.memory.pss_kb:>8} {measured.memory.rss_kb:>9} {_data_cell(measured):>9} "
            f"{_apk_cell(measured):>7} {objects.activities:>10} {objects.views:>6} "
            f"{objects.app_contexts:>9} {objects.web_views:>9}"
        )
    if len(runs) > 1:
        total = median(measured.launch.total_ms for measured in runs)
        pss = median(measured.memory.pss_kb for measured in runs)
        rows.append(
            f"{'median':<12} {'':<6} {total:>8.1f} {pss:>8.1f} {'':>9} {'':>9} {'':>7} {'':>10} {'':>6} {'':>9} {'':>9}"
        )
    if any(measured.storage is None for measured in runs):
        rows.append(
            "storage: n/a where dumpsys diskstats reports totals without 'Package Names' (the emulator's output)"
        )
    return "\n".join(rows)


def main(argv: list[str]) -> int:
    if len(argv) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <driver-output-directory>")
    print(report(pathlib.Path(argv[0])))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
