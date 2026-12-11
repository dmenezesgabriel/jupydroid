#!/usr/bin/env python3
"""Where proot puts its tracer and its syscall-heavy tracees, read off the tablet.

The device half is `scripts/proot-affinity-probe.sh`, pushed by `scripts/proot-bench-setup.sh`
beside the variants under `/data/local/tmp/pb`; nothing here touches the app's Spaces or
sign-ins.  It runs two guest programs under one variant - one that stops often and then computes
for long, one that sets its own affinity - and samples every process's `Cpus_allowed_list`.

    python3 scripts/proot_affinity_probe.py shipped

Exits 0 when every verdict below holds, 1 when one does not: an unpinned build fails
`tracer_on_home_cpu`, and a build that pins without translating `sched_getaffinity` fails
`guest_sees_every_cpu`.

Tests in `scripts/proot_affinity_probe_test.py`.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from collections.abc import Callable, Sequence
from dataclasses import dataclass

PROBE_SCRIPT = "sh /data/local/tmp/pb/affinity-probe.sh"
#: The phases the device half names, in the order it runs them.
PHASES = ("busy", "guest")

Runner = Callable[[str], str]


class ProbeFailed(Exception):
    """The device half printed no reading: it failed, or wrote a line this parser does not know."""


@dataclass(frozen=True)
class Sample:
    """One process's allowed CPUs at one moment of one phase.

    `tracer` is true for the variant's own proot; each guest program runs under a proot of its
    own, so the device half prints `PROOT` again before every phase that starts one.
    """

    phase: str
    pid: int
    mask: frozenset[int]
    tracer: bool


@dataclass(frozen=True)
class ProbeRun:
    capacities: dict[int, int]
    samples: tuple[Sample, ...]
    guest_a: tuple[str, ...]
    guest_b: tuple[str, ...]


@dataclass(frozen=True)
class Verdict:
    name: str
    held: bool
    detail: str


def _whole(token: str, line: str, name: str) -> int:
    try:
        return int(token)
    except ValueError as error:
        raise ProbeFailed(f"expected an integer after {name}; got {line!r}") from error


def parse_mask(text: str) -> frozenset[int]:
    """Reads a `/proc/<pid>/status` CPU list such as `0-5,7`.

    `parse_mask("0-2")` is CPUs 0, 1 and 2; `parse_mask("7")` is CPU 7 alone.
    """
    cpus: set[int] = set()
    for part in text.split(","):
        if not part:
            raise ProbeFailed(f"expected a CPU list such as '0-5,7'; got {text!r}")
        low, _, high = part.partition("-")
        first = _whole(low, text, "a CPU list")
        last = _whole(high, text, "a CPU range") if high else first
        if last < first:
            raise ProbeFailed(f"expected a CPU range's end at or above its start; got {text!r}")
        cpus.update(range(first, last + 1))
    return frozenset(cpus)


def _sample(line: str, parts: Sequence[str], tracer: int) -> Sample:
    if len(parts) != 4:
        raise ProbeFailed(f"expected 'SAMPLE <phase> <pid> <cpus>'; got {line!r}")
    if parts[1] not in PHASES:
        raise ProbeFailed(f"expected a phase out of {', '.join(PHASES)}; got {line!r}")
    pid = _whole(parts[2], line, "the sample's pid")
    return Sample(phase=parts[1], pid=pid, mask=parse_mask(parts[3]), tracer=pid == tracer)


def parse_probe(text: str) -> ProbeRun:
    """Reads the device half's record: capacities, the tracer's pid, samples, guest transcripts.

    `parse_probe("CAPACITY 0 440\\nPROOT 1\\nSAMPLE busy 1 7\\nEND\\n")` is one phase of a pinned
    tracer on CPU 7, with no guest transcript.
    """
    capacities: dict[int, int] = {}
    tracer: int | None = None
    samples: list[Sample] = []
    guest_a: list[str] = []
    guest_b: list[str] = []
    ended = False
    for line in text.splitlines():
        parts = line.split()
        if not parts:
            continue
        match parts[0]:
            case "CAPACITY":
                capacities[_whole(parts[1], line, "CAPACITY")] = _whole(parts[2], line, "CAPACITY")
            case "PROOT":
                tracer = _whole(parts[1], line, "PROOT")
            case "SAMPLE":
                if tracer is None:
                    raise ProbeFailed(f"PROOT must name the tracer before its samples; got {line!r}")
                samples.append(_sample(line, parts, tracer))
            case "GUEST_A":
                guest_a.append(line.partition(" ")[2])
            case "GUEST_B":
                guest_b.append(line.partition(" ")[2])
            case "END":
                ended = True
            case _:
                raise ProbeFailed(f"expected CAPACITY, PROOT, SAMPLE, GUEST_A, GUEST_B, GUEST_C or END; got {line!r}")
    if not ended:
        raise ProbeFailed(f"the probe stopped before END; got {text!r}")
    if tracer is None:
        raise ProbeFailed(f"PROOT names the tracer and is missing; got {text!r}")
    if len(capacities) < 2:
        raise ProbeFailed(f"CAPACITY names the device's CPUs and gave fewer than two; got {text!r}")
    return ProbeRun(
        capacities=capacities,
        samples=tuple(samples),
        guest_a=tuple(guest_a),
        guest_b=tuple(guest_b),
    )


def home_cpu(run: ProbeRun) -> int:
    """The CPU with the highest capacity; a tie goes to the higher-numbered one, as proot reads it."""
    return max(run.capacities, key=lambda cpu: (run.capacities[cpu], cpu))


def all_cpus(run: ProbeRun) -> frozenset[int]:
    return frozenset(run.capacities)


def _phase(run: ProbeRun, phase: str, tracer: bool | None = None) -> list[Sample]:
    return [sample for sample in run.samples if sample.phase == phase and (tracer is None or sample.tracer == tracer)]


def _tracee_pids(run: ProbeRun, phase: str) -> list[int]:
    return list(dict.fromkeys(sample.pid for sample in _phase(run, phase, tracer=False)))


def _guest_mask(lines: Sequence[str], name: str) -> frozenset[int] | None:
    for line in lines:
        if line.startswith(name + " "):
            try:
                return parse_mask(line.partition(" ")[2])
            except ProbeFailed:
                return None
    return None


def _verdict(name: str, held: bool, detail: str) -> Verdict:
    return Verdict(name=name, held=held, detail=detail)


def _tracer_verdict(run: ProbeRun, home: int) -> Verdict:
    samples = _phase(run, "busy", tracer=True)
    pinned = [sample for sample in samples if sample.mask == frozenset({home})]
    held = len(samples) >= 5 and len(pinned) * 5 >= len(samples) * 4
    return _verdict(
        "tracer_on_home_cpu",
        held,
        f"proot on CPU {home} in {len(pinned)} of {len(samples)} busy samples",
    )


def _joined_tracee(run: ProbeRun, home: int) -> int | None:
    """The first tracee that sat on the home CPU for at least three busy samples."""
    for pid in _tracee_pids(run, "busy"):
        samples = [sample for sample in _phase(run, "busy") if sample.pid == pid]
        if len([sample for sample in samples if sample.mask == frozenset({home})]) >= 3:
            return pid
    return None


def _tracee_verdict(run: ProbeRun, home: int) -> Verdict:
    pid = _joined_tracee(run, home)
    if pid is None:
        return _verdict("syscall_heavy_tracee_joins_it", False, f"no tracee sat on CPU {home} for three busy samples")
    return _verdict("syscall_heavy_tracee_joins_it", True, f"pid {pid} sat on CPU {home} in the busy phase")


def _released_verdict(run: ProbeRun, home: int) -> Verdict:
    pid = _joined_tracee(run, home)
    if pid is None:
        return _verdict("computing_tracee_released", False, "no pinned tracee was sampled to release")
    samples = [sample for sample in _phase(run, "busy") if sample.pid == pid]
    indices = [index for index, sample in enumerate(samples) if sample.mask == frozenset({home})]
    left = len(samples) - indices[-1] - 1
    return _verdict(
        "computing_tracee_released",
        left >= 2,
        f"pid {pid} left CPU {home} for the last {left} of {len(samples)} busy samples while it computed",
    )


def _guest_cpus_verdict(run: ProbeRun) -> Verdict:
    seen = _guest_mask(run.guest_a, "AFFINITY_BUSY")
    held = seen == all_cpus(run)
    return _verdict(
        "guest_sees_every_cpu",
        held,
        f"a pinned guest thread read {sorted(seen) if seen else 'no mask'}, the device has {sorted(all_cpus(run))}",
    )


def _guest_sticks_verdict(run: ProbeRun) -> Verdict:
    seen = _guest_mask(run.guest_b, "AFFINITY_GUEST")
    samples = [
        sample
        for pid in _tracee_pids(run, "guest")
        for sample in _phase(run, "guest")
        if sample.pid == pid and sample.mask == frozenset({2})
    ]
    held = seen == frozenset({2}) and len(samples) >= 3
    mask = sorted(seen) if seen else "no mask"
    return _verdict(
        "guest_affinity_sticks",
        held,
        f"a guest that asked for CPU 2 read {mask} and was sampled there {len(samples)} times",
    )


def verdicts(run: ProbeRun) -> list[Verdict]:
    """Every question the probe asks of one variant, in the order a person reads them."""
    home = home_cpu(run)
    return [
        _tracer_verdict(run, home),
        _tracee_verdict(run, home),
        _released_verdict(run, home),
        _guest_cpus_verdict(run),
        _guest_sticks_verdict(run),
    ]


@dataclass(frozen=True)
class DeviceRunner:
    """Runs the probe for one variant on the tablet through the pushed script."""

    serial: str
    adb: str = "adb"
    timeout_seconds: int = 180

    def __call__(self, variant: str) -> str:
        result = subprocess.run(
            [self.adb, "-s", self.serial, "shell", PROBE_SCRIPT, variant],
            check=False,
            capture_output=True,
            text=True,
            timeout=self.timeout_seconds,
        )
        if result.returncode != 0:
            raise ProbeFailed(f"{variant} failed: {result.stdout.strip()} {result.stderr.strip()}")
        return result.stdout


def print_report(variant: str, found: Sequence[Verdict]) -> None:
    """The table the commit body pastes: each question, whether it held, and the reading behind it."""
    print(f"variant\t{variant}")
    print("verdict\theld\tdetail")
    for verdict in found:
        print(f"{verdict.name}\t{'yes' if verdict.held else 'no'}\t{verdict.detail}")


def main(argv: Sequence[str], runner: Runner | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0] if __doc__ else "")
    parser.add_argument("variants", nargs="+", help="variant directories under /data/local/tmp/pb/v")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""))
    arguments = parser.parse_args(argv)
    if runner is None:
        if not arguments.serial:
            parser.error("name the tablet with --serial or ANDROID_SERIAL; two devices are often attached")
        runner = DeviceRunner(arguments.serial)
    failed = False
    for variant in arguments.variants:
        found = verdicts(parse_probe(runner(variant)))
        print_report(variant, found)
        failed = failed or not all(verdict.held for verdict in found)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
