#!/usr/bin/env python3
"""What a preloaded fast lane could take off a proot run, measured before it is written.

The question is a bound, not a guess: every syscall proot traps is one round trip between tracee
and tracer, so a library that answers a call itself can save at most that round trip. This script
turns the trapped calls of each bench case (`scripts/proot-syscall-count.patch`, a measurement-only
build of proot that dumps its counts) and the per-call round trip on this build (the bench's
`stat-loop` case) into the speedup each case could reach if *every* trapped call were answered
locally. A bound under the gate on every case a person waits for settles the question without
writing the library; a bound above it says the prototype is worth its cost.

    python3 scripts/proot_syscall_count.py --counts /tmp/pb/counts \
        --bench /tmp/pb/bench.tsv --variant shipped --stat-loop-calls 5000

Tests in `scripts/proot_syscall_count_test.py`. A measurement, not a gate: it prints a table and a
verdict and exits 0.
"""

from __future__ import annotations

import argparse
import statistics
import sys
from collections.abc import Sequence
from dataclasses import dataclass
from pathlib import Path

#: The aarch64 syscall numbers proot 5.4.0 traps whose answer a preloaded library could give
#: itself: `src/syscall/seccomp.c` filters these, `src/syscall/sysnums-arm64.h` numbers them, and
#: `proot-bench-case.sh` sets `PYTHON...` numbers nowhere else. `close` (57) and `fstat` (80) are
#: absent from proot's filter, so they cost no stop and a library takes nothing away.
FAST_LANE_SYSCALLS: dict[int, str] = {
    8: "getxattr",
    9: "lgetxattr",
    11: "listxattr",
    12: "llistxattr",
    43: "statfs",
    48: "faccessat",
    78: "readlinkat",
    79: "newfstatat",
    264: "name_to_handle_at",
    291: "statx",
    439: "faccessat2",
}

#: The one case the library's own delivered gains are known for from the reference, and the four
#: waits a person actually meets in a Space. `ls-lR` is the diagnostic: it walks a tree, it is not
#: a wait anyone sits through (`omalauncher@6b30eec9` measures `ls -lR` 1.8x, python imports 1.07x).
PERSON_FACING = ("warm-boot", "kernel-first-reply", "import-pandas", "pip-wheel")
ADVISORY = "ls-lR"

#: The bound is an upper one: the library answers only calls libc makes, so ld.so's own lookups,
#: static programs and calls libc makes inside itself stay trapped (`omalauncher@6b30eec9`
#: `scripts/proot-bench/README.md`). A case whose *bound* only just clears a visible win therefore
#: has none, and 1.30 leaves that room; fixed before the tablet was read, not after.
GATE = 1.30

#: What a case's bound is capped at when its trapped calls would cost more than the case took.
CAPPED_SHARE = 0.98


class CountFailed(Exception):
    """A dump, a bench table or an arithmetic step that cannot be read."""


@dataclass(frozen=True)
class CaseCeiling:
    case: str
    median_ms: float
    answerable: int
    ceiling: float
    capped: bool = False


@dataclass(frozen=True)
class Height:
    """How much of each case's time is trapped-syscall round trips, and the widest case."""

    widest_case: str
    gate: float
    person_facing_over_gate: tuple[str, ...]

    @property
    def adopt(self) -> bool:
        """Whether a person-facing case's bound earns the fast lane's own prototype."""
        return bool(self.person_facing_over_gate)


@dataclass(frozen=True)
class Report:
    per_call_microseconds: float
    ceilings: dict[str, float]
    rows: list[CaseCeiling]
    decision: Height


def parse_counts(dump: str) -> dict[str, int]:
    """Sums one proot run's dump; two `79` lines are added, not replaced."""
    counts: dict[str, int] = {}
    for line in dump.splitlines():
        fields = line.split()
        if not fields:
            continue
        if len(fields) != 2:
            raise CountFailed(f"expected '<key> <count>' per line; got {line!r}")
        key, value = fields
        try:
            number = int(value)
        except ValueError as error:
            raise CountFailed(f"expected a numeric count; got {line!r}") from error
        counts[key] = counts.get(key, 0) + number
    return counts


def addressable(counts: dict[str, int]) -> dict[str, int]:
    """The counts a preloaded library could answer itself, by name; e.g. `{"newfstatat": 10}`."""
    answerable: dict[str, int] = {}
    for key, count in counts.items():
        name = _addressable_name(key)
        if name is None:
            continue
        answerable[name] = answerable.get(name, 0) + count
    return answerable


def _addressable_name(key: str) -> str | None:
    if key == "openat-ro":
        return key
    if not key.isdigit():
        return None
    return FAST_LANE_SYSCALLS.get(int(key))


def saved_milliseconds(answerable: int, per_call_microseconds: float) -> float:
    """What the trapped calls' round trips cost in all, e.g. `saved_milliseconds(49000, 34)` -> 1666."""
    if answerable < 0 or per_call_microseconds <= 0:
        raise CountFailed(
            f"expected positive calls and a positive round trip; got {answerable} and {per_call_microseconds}"
        )
    return answerable * per_call_microseconds / 1000.0


def ceiling(case_ms: float, answerable: int, per_call_microseconds: float) -> float:
    """The speedup if every trapped call were free, e.g. `ceiling(3490, 49000, 34)` -> 1.91.

    A case whose calls would cost more than the case took is capped at 98 % of its own duration:
    the per-call cost is measured on one deep path and the case's average call is cheaper, so the
    bound there is the whole case, and `CaseCeiling.capped` says so rather than the arithmetic.
    """
    saved_ms = min(saved_milliseconds(answerable, per_call_microseconds), case_ms * CAPPED_SHARE)
    return case_ms / (case_ms - saved_ms)


def per_call_microseconds(stat_loop_ms: float, calls: int) -> float:
    """The round trip one trapped stat costs, from the bench's loop of `calls` stats."""
    if calls <= 0:
        raise CountFailed(f"expected a positive number of stats; got {calls}")
    return stat_loop_ms * 1000.0 / calls


def medians(table: str, variant: str) -> dict[str, float]:
    """Each case's median for one variant, out of `scripts/proot_bench.py --out`'s TSV."""
    samples: dict[str, list[float]] = {}
    for line in table.splitlines():
        fields = line.split("\t")
        if len(fields) < 4 or fields[1] != variant:
            continue
        try:
            samples.setdefault(fields[0], []).append(float(fields[3]))
        except ValueError as error:
            raise CountFailed(f"expected numeric milliseconds; got {line!r}") from error
    if not samples:
        raise CountFailed(f"expected at least one row of variant {variant!r}; got none")
    return {case: statistics.median(values) for case, values in samples.items()}


def verdict(ceilings: dict[str, float], person_facing: Sequence[str], gate: float) -> Height:
    """Whether any case a person waits for has a bound at or above the gate of `gate`."""
    missing = [case for case in person_facing if case not in ceilings]
    if missing:
        raise CountFailed(f"expected a ceiling for every person-facing case; got no {missing}")
    return Height(
        widest_case=max(ceilings, key=lambda case: ceilings[case]),
        gate=gate,
        person_facing_over_gate=tuple(case for case in person_facing if ceilings[case] >= gate),
    )


def measure(counts_dir: Path, bench: Path, variant: str, stat_loop_calls: int, gate: float = GATE) -> Report:
    """Joins every `<case>.counts` dump to the bench's medians and bounds each case."""
    case_medians = medians(bench.read_text(encoding="utf-8"), variant)
    if "stat-loop" not in case_medians:
        raise CountFailed(f"expected a stat-loop row for {variant!r}; got {sorted(case_medians)}")
    round_trip = per_call_microseconds(case_medians["stat-loop"], stat_loop_calls)
    rows: list[CaseCeiling] = []
    for dump in sorted(counts_dir.glob("*.counts")):
        case = dump.stem
        if case not in case_medians:
            raise CountFailed(f"expected a bench row for {case!r}; got {sorted(case_medians)}")
        calls = sum(addressable(parse_counts(dump.read_text(encoding="utf-8"))).values())
        capped = saved_milliseconds(calls, round_trip) >= case_medians[case]
        rows.append(
            CaseCeiling(case, case_medians[case], calls, ceiling(case_medians[case], calls, round_trip), capped)
        )
    if not rows:
        raise CountFailed(f"expected at least one *.counts dump in {counts_dir}; got none")
    ceilings = {row.case: row.ceiling for row in rows}
    return Report(round_trip, ceilings, rows, verdict(ceilings, PERSON_FACING, gate=gate))


def render(rows: Sequence[CaseCeiling], per_call_microseconds: float) -> str:
    """The table the commit body pastes: case, median, trapped calls and the bound."""
    lines = [f"per_call_us\t{per_call_microseconds:.1f}"]
    lines.append("case\tmedian_ms\tanswerable_calls\tceiling")
    for row in rows:
        mark = " (capped)" if row.capped else ""
        lines.append(f"{row.case}\t{row.median_ms:.0f}\t{row.answerable}\t{row.ceiling:.3f}{mark}")
    return "\n".join(lines)


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0] if __doc__ else "")
    parser.add_argument("--counts", required=True, help="directory of <case>.counts dumps")
    parser.add_argument("--bench", required=True, help="proot_bench.py --out TSV")
    parser.add_argument("--variant", default="shipped")
    parser.add_argument("--stat-loop-calls", type=int, required=True)
    parser.add_argument("--gate", type=float, default=GATE, help="the bound a prototype must clear")
    parser.add_argument("--out", help="write the table as TSV")
    arguments = parser.parse_args(argv)

    try:
        report = measure(
            Path(arguments.counts), Path(arguments.bench), arguments.variant, arguments.stat_loop_calls, arguments.gate
        )
    except CountFailed as failure:
        print(f"FAIL {failure}", file=sys.stderr)
        return 1

    table = render(report.rows, report.per_call_microseconds)
    print(table)
    if arguments.out:
        Path(arguments.out).write_text(table + "\n", encoding="utf-8")
    decision = report.decision
    for case in PERSON_FACING:
        print(f"{case}\t{report.ceilings[case]:.3f}", file=sys.stderr)
    print(
        f"verdict\t{'adopt' if decision.adopt else 'reject'}\tgate={decision.gate}"
        f"\twidest={decision.widest_case}\tover_gate={','.join(decision.person_facing_over_gate) or '-'}",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
