#!/usr/bin/env python3
"""What the app's own rendering cost, read out of `dumpsys gfxinfo <package>`.

Android counts every frame the process drew, how many missed their deadline, the percentile
frame times, and which stage was slow when one was. The frame budget at 60 Hz is 16.7 ms, so a
p90 or p99 past it is a scroll a person feels; the percentile the platform prints is the reading,
not a computation over the histogram.

**A measurement, not a gate.** It reports what the process drew and exits 0.

    adb shell dumpsys gfxinfo com.jupydroid.app > 02-scroll/gfxinfo.txt
    python3 scripts/read_gfxinfo.py 02-scroll/gfxinfo.txt

Tests in read_gfxinfo_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import re
import sys
from statistics import median

_IDENTITY = re.compile(r"^\*\* Graphics info for pid (\d+) \[([^\]]+)\] \*\*$", re.MULTILINE)
_FRAMES = re.compile(r"^Total frames rendered: (\d+)$", re.MULTILINE)
_JANKY = re.compile(r"^Janky frames: (\d+) \(([\d.]+)%\)$", re.MULTILINE)
_PERCENTILE = {
    "p50_ms": "50th percentile",
    "p90_ms": "90th percentile",
    "p95_ms": "95th percentile",
    "p99_ms": "99th percentile",
}
_CAUSES = {
    "missed_vsync": "Missed Vsync",
    "high_input_latency": "High input latency",
    "slow_ui_thread": "Slow UI thread",
    "slow_bitmap_uploads": "Slow bitmap uploads",
    "slow_draw_commands": "Slow issue draw commands",
    "deadline_missed": "Frame deadline missed",
}


@dataclasses.dataclass(frozen=True)
class FrameStatistics:
    """One `gfxinfo` reading: what the process drew and how much of it missed its deadline."""

    package: str
    pid: int
    frames: int
    janky_frames: int
    janky_percent: float
    p50_ms: int
    p90_ms: int
    p95_ms: int
    p99_ms: int
    missed_vsync: int
    high_input_latency: int
    slow_ui_thread: int
    slow_bitmap_uploads: int
    slow_draw_commands: int
    deadline_missed: int


def _search(pattern: re.Pattern[str], text: str, name: str, shape: str) -> re.Match[str]:
    found = pattern.search(text)
    if found is None:
        raise ValueError(f"no {name} in the gfxinfo output; expected {shape}; got {text[:200]!r}")
    return found


def _count(text: str, name: str) -> int:
    """The current `Number <name>` line, never its legacy twin below it."""
    return int(
        _search(
            re.compile(rf"^Number {re.escape(name)}: (\d+)$", re.MULTILINE), text, name, f"'Number {name}: <n>'"
        ).group(1)
    )


def _percentile(text: str, name: str) -> int:
    return int(
        _search(
            re.compile(rf"^{re.escape(name)}: (\d+)ms$", re.MULTILINE), text, name, f"'{name}: <milliseconds>ms'"
        ).group(1)
    )


def frames_of(output: str) -> FrameStatistics:
    """The reading in one `dumpsys gfxinfo <package>` output.

    ```
    frames_of(open("02-scroll/gfxinfo.txt").read()).p99_ms  # -> 40
    ```
    """
    identity = _search(_IDENTITY, output, "process identity", "'** Graphics info for pid <pid> [<package>] **'")
    frames = int(_search(_FRAMES, output, "Total frames rendered", "'Total frames rendered: <n>'").group(1))
    janky = _search(_JANKY, output, "Janky frames", "'Janky frames: <n> (<percent>%)'")
    return FrameStatistics(
        package=identity.group(2),
        pid=int(identity.group(1)),
        frames=frames,
        janky_frames=int(janky.group(1)),
        janky_percent=float(janky.group(2)),
        **{field: _percentile(output, name) for field, name in _PERCENTILE.items()},
        **{field: _count(output, name) for field, name in _CAUSES.items()},
    )


def _median_cell(values: list[float]) -> str:
    middle = median(values)
    return f"{middle:.0f}" if middle == int(middle) else f"{middle:.1f}"


def report(samples: list[tuple[str, FrameStatistics]]) -> str:
    """A table of one reading per state, then a median row when there is more than one."""
    rows = [
        f"{'state':<14} {'frames':>6} {'janky':>6} {'janky%':>7} {'p50_ms':>6} "
        f"{'p90_ms':>6} {'p95_ms':>6} {'p99_ms':>6} {'deadline':>8} {'slow_ui':>7}"
    ]
    for label, frames in samples:
        rows.append(
            f"{label:<14} {frames.frames:>6} {frames.janky_frames:>6} {frames.janky_percent:>7.2f} "
            f"{frames.p50_ms:>6} {frames.p90_ms:>6} {frames.p95_ms:>6} {frames.p99_ms:>6} "
            f"{frames.deadline_missed:>8} {frames.slow_ui_thread:>7}"
        )
    if len(samples) > 1:
        rows.append(
            f"{'median':<14} {_median_cell([float(f.frames) for _, f in samples]):>6} "
            f"{_median_cell([float(f.janky_frames) for _, f in samples]):>6} "
            f"{_median_cell([f.janky_percent for _, f in samples]):>7} "
            f"{_median_cell([float(f.p50_ms) for _, f in samples]):>6} "
            f"{_median_cell([float(f.p90_ms) for _, f in samples]):>6} "
            f"{_median_cell([float(f.p95_ms) for _, f in samples]):>6} "
            f"{_median_cell([float(f.p99_ms) for _, f in samples]):>6} "
            f"{_median_cell([float(f.deadline_missed) for _, f in samples]):>8} "
            f"{_median_cell([float(f.slow_ui_thread) for _, f in samples]):>7}"
        )
    return "\n".join(rows)


def _label_of(path: pathlib.Path) -> str:
    return path.parent.name or path.stem


def main(argv: list[str]) -> int:
    if not argv:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <gfxinfo.txt> [<another> ...]")
    paths = [pathlib.Path(argument) for argument in argv]
    print(report([(_label_of(path), frames_of(path.read_text(encoding="utf-8"))) for path in paths]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
