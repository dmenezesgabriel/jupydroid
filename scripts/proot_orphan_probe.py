#!/usr/bin/env python3
"""What a SIGKILLed proot leaves behind, read off the tablet.

The device half is `scripts/proot-orphan-probe.sh`, pushed by `scripts/proot-bench-setup.sh`
beside the variants under `/data/local/tmp/pb`; nothing here touches the app's Spaces or
sign-ins. The probe starts a variant's proot running a shell that waits on a child, records
every process proot traces, SIGKILLs proot - which is what Android's phantom-process killer and
the kernel's OOM killer do to a single process of an app - and samples the leftovers a second
apart.

    python3 scripts/proot_orphan_probe.py shipped

Exits 0 when no tracee answers after the kill, 1 when one does. A tracee that survives has lost
its tracer: proot's seccomp filter sends its path and wait4 syscalls to a tracer that is gone, so
each answers ENOSYS.

Tests in `scripts/proot_orphan_probe_test.py`.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from collections.abc import Callable, Sequence
from dataclasses import dataclass

PROBE_SCRIPT = "sh /data/local/tmp/pb/orphan-probe.sh"

Runner = Callable[[str], str]


class ProbeFailed(Exception):
    """The device half printed no reading: it failed, or wrote a line this parser does not know."""


@dataclass(frozen=True)
class Sample:
    state: str
    ticks: int


@dataclass(frozen=True)
class Tracee:
    pid: int
    before: Sample | None
    after: Sample | None


@dataclass(frozen=True)
class ProbeRun:
    clk_tck: int
    wall_ms: int
    proot_pid: int
    tracees: tuple[Tracee, ...]


@dataclass(frozen=True)
class Leftover:
    pid: int
    state: str
    cpu_percent: float
    zombie: bool


def _whole(token: str, line: str, name: str) -> int:
    try:
        return int(token)
    except ValueError as error:
        raise ProbeFailed(f"expected an integer after {name}; got {line!r}") from error


def _parse_sample(parts: Sequence[str], line: str, samples: dict[tuple[int, int], Sample]) -> None:
    if len(parts) != 5:
        raise ProbeFailed(f"expected 'SAMPLE <0|1> <pid> <state> <ticks>'; got {line!r}")
    index = _whole(parts[1], line, "SAMPLE")
    if index not in (0, 1):
        raise ProbeFailed(f"expected sample index 0 or 1; got {line!r}")
    samples[index, _whole(parts[2], line, "the sample's pid")] = Sample(
        state=parts[3], ticks=_whole(parts[4], line, "the sample's ticks")
    )


def parse_probe(text: str) -> ProbeRun:
    """Reads the device half's record: a clock, the pids, two post-kill samples of each tracee.

    `parse_probe("CLK_TCK 100\\nPROOT 1\\nTRACEE 2\\nSAMPLE 1 2 R 5\\nWALL_MS 1000\\nEND\\n")` is
    one tracee still running a second after its tracer was killed.
    """
    clk_tck: int | None = None
    wall_ms: int | None = None
    proot_pid: int | None = None
    tracee_pids: list[int] = []
    samples: dict[tuple[int, int], Sample] = {}
    ended = False
    for line in text.splitlines():
        parts = line.split()
        if not parts:
            continue
        match parts[0]:
            case "CLK_TCK":
                clk_tck = _whole(parts[1], line, "CLK_TCK")
            case "PROOT":
                proot_pid = _whole(parts[1], line, "PROOT")
            case "TRACEE":
                tracee_pids.append(_whole(parts[1], line, "TRACEE"))
            case "KILL":
                _whole(parts[1], line, "KILL")
            case "WALL_MS":
                wall_ms = _whole(parts[1], line, "WALL_MS")
            case "SAMPLE":
                _parse_sample(parts, line, samples)
            case "END":
                ended = True
            case _:
                raise ProbeFailed(f"expected CLK_TCK, PROOT, TRACEE, KILL, WALL_MS, SAMPLE or END; got {line!r}")
    if not ended:
        raise ProbeFailed(f"the probe stopped before END; got {text!r}")
    if proot_pid is None:
        raise ProbeFailed(f"PROOT names the killed tracer and is missing; got {text!r}")
    if clk_tck is None or clk_tck <= 0:
        raise ProbeFailed(f"CLK_TCK states the ticks per second and must be positive; got {text!r}")
    if wall_ms is None or wall_ms <= 0:
        raise ProbeFailed(f"WALL_MS states the sampling interval and must be positive; got {text!r}")
    unknown = {pid for _, pid in samples} - set(tracee_pids)
    if unknown:
        raise ProbeFailed(f"samples name pids no TRACEE line recorded: {sorted(unknown)}")
    return ProbeRun(
        clk_tck=clk_tck,
        wall_ms=wall_ms,
        proot_pid=proot_pid,
        tracees=tuple(
            Tracee(pid=pid, before=samples.get((0, pid)), after=samples.get((1, pid))) for pid in tracee_pids
        ),
    )


def _cpu_percent(run: ProbeRun, tracee: Tracee, after: Sample) -> float:
    if tracee.before is None:
        return 0.0
    delta_ticks = max(0, after.ticks - tracee.before.ticks)
    return 100.0 * delta_ticks / run.clk_tck / (run.wall_ms / 1000.0)


def leftovers(run: ProbeRun) -> list[Leftover]:
    """Every traced process that answered the last sample, with what it burned since the first."""
    found = [
        Leftover(
            pid=tracee.pid,
            state=tracee.after.state,
            cpu_percent=_cpu_percent(run, tracee, tracee.after),
            zombie=tracee.after.state == "Z",
        )
        for tracee in run.tracees
        if tracee.after is not None
    ]
    return found


@dataclass(frozen=True)
class DeviceRunner:
    """Runs the probe for one variant on the tablet through the pushed script."""

    serial: str
    adb: str = "adb"

    def __call__(self, variant: str) -> str:
        result = subprocess.run(
            [self.adb, "-s", self.serial, "shell", PROBE_SCRIPT, variant],
            check=False,
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            raise ProbeFailed(f"{variant} failed: {result.stdout.strip()} {result.stderr.strip()}")
        return result.stdout


def print_report(run: ProbeRun, found: Sequence[Leftover]) -> None:
    """The table the commit body pastes: each leftover, its state and the CPU it burned."""
    print("pid\tstate\tcpu_percent\tzombie")
    for leftover in found:
        print(f"{leftover.pid}\t{leftover.state}\t{leftover.cpu_percent:.1f}\t{'yes' if leftover.zombie else 'no'}")
    print(f"proot\t{run.proot_pid}\ttracees\t{len(run.tracees)}\tleftovers\t{len(found)}", file=sys.stderr)


def main(argv: Sequence[str], runner: Runner | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0] if __doc__ else "")
    parser.add_argument("variants", nargs="+", help="variant directories under /data/local/tmp/pb/v")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""))
    arguments = parser.parse_args(argv)
    if runner is None:
        if not arguments.serial:
            parser.error("name the tablet with --serial or ANDROID_SERIAL; two devices are often attached")
        runner = DeviceRunner(arguments.serial)
    worst = 0
    for variant in arguments.variants:
        run = parse_probe(runner(variant))
        found = leftovers(run)
        print(f"variant\t{variant}")
        print_report(run, found)
        worst = max(worst, 1 if found else 0)
    return worst


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
