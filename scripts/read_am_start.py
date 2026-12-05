#!/usr/bin/env python3
"""What an `am start -W` launch cost, read from the command's own output.

`ActivityTaskManager` reports `TotalTime` (the activity's own start) and `WaitTime` (the launch's
wait, which includes the activity's start). `read_am_start.py` turns one or more captured runs into
a table, with a median row when there is more than one, so a cold path is a reading rather than a
feeling about one. `scripts/cold_path_report.py` reads the stage split behind the same launch from
the logcat.

**A measurement, not a gate.** It reports what a run cost and exits 0.

    python3 scripts/read_am_start.py captures/run-1/am-start.txt captures/run-2/am-start.txt

Tests in read_am_start_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import re
import sys
from statistics import median

_STATUS = re.compile(r"^Status:\s*(\S+)$", re.MULTILINE)
_STATE = re.compile(r"^LaunchState:\s*(\S+)$", re.MULTILINE)
_ACTIVITY = re.compile(r"^Activity:\s*(\S+)$", re.MULTILINE)
_TOTAL = re.compile(r"^TotalTime:\s*(\d+)$", re.MULTILINE)
_WAIT = re.compile(r"^WaitTime:\s*(\d+)$", re.MULTILINE)


@dataclasses.dataclass(frozen=True)
class Launch:
    """One `am start -W` run: what it started and what it cost."""

    status: str
    state: str
    activity: str
    total_ms: int
    wait_ms: int

    @property
    def cold(self) -> bool:
        """Whether the platform called this launch cold (`LaunchState: COLD`)."""
        return self.state == "COLD"


def _field(pattern: re.Pattern[str], text: str, name: str, shape: str) -> str:
    """The first match of [pattern], or the failure that names what the output was expected to hold."""
    found = pattern.search(text)
    if found is None:
        raise ValueError(f"no {name} in the am start output; expected a line {shape}; got {text[:200]!r}")
    return found.group(1)


def launch_of(output: str) -> Launch:
    """The launch in one `am start -W` output.

    ```
    launch_of(open("run-1/am-start.txt").read())  # -> Launch(..., total_ms=701, wait_ms=751)
    ```
    """
    return Launch(
        status=_field(_STATUS, output, "Status", "'Status: <status>'"),
        state=_field(_STATE, output, "LaunchState", "'LaunchState: <COLD|WARM>'"),
        activity=_field(_ACTIVITY, output, "Activity", "'Activity: <package>/<activity>'"),
        total_ms=int(_field(_TOTAL, output, "TotalTime", "'TotalTime: <milliseconds>'")),
        wait_ms=int(_field(_WAIT, output, "WaitTime", "'WaitTime: <milliseconds>'")),
    )


def report(runs: list[tuple[str, Launch]]) -> str:
    """A table of one launch per run, then the median of each time when there is more than one."""
    rows = [f"{'run':<12} {'state':<6} {'total_ms':>8} {'wait_ms':>8}"]
    for label, launch in runs:
        rows.append(f"{label:<12} {launch.state:<6} {launch.total_ms:>8} {launch.wait_ms:>8}")
    if len(runs) > 1:
        totals = [launch.total_ms for _, launch in runs]
        waits = [launch.wait_ms for _, launch in runs]
        rows.append(f"{'median':<12} {'':<6} {median(totals):>8.1f} {median(waits):>8.1f}")
    return "\n".join(rows)


def _label_of(path: pathlib.Path) -> str:
    """The run directory's name, so `run-1/am-start.txt` reads as `run-1`."""
    return path.parent.name or path.stem


def main(argv: list[str]) -> int:
    if not argv:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <am-start.txt> [<another> ...]")
    paths = [pathlib.Path(argument) for argument in argv]
    runs = [(_label_of(path), launch_of(path.read_text(encoding="utf-8"))) for path in paths]
    print(report(runs))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
