#!/usr/bin/env python3
"""A/B benchmark of proot variants on the tablet, as a table a verdict can be read off.

The device half is `scripts/proot-bench-case.sh`, pushed by `scripts/proot-bench-setup.sh` beside
variants under `/data/local/tmp/pb`; nothing here touches the app's Spaces or sign-ins.

    python3 scripts/proot_bench.py --variants shipped,candidate --rounds 5

Every round runs every (variant, case) pair once, in a freshly shuffled order, so thermal drift and
background noise hit all variants alike. A speedup counts only when the whole bootstrap 95 %
confidence interval of the ratio is above 1.0, and a case whose outputs differ between variants is
a correctness failure, not a speed verdict.

Tests in `scripts/proot_bench_test.py`.
"""

from __future__ import annotations

import argparse
import os
import random
import statistics
import subprocess
import sys
from collections.abc import Callable, Iterable, Sequence
from dataclasses import dataclass

CASES = ("warm-boot", "kernel-first-reply", "import-pandas", "pip-wheel", "ls-lR", "parallel-hash")
CASE_SCRIPT = "sh /data/local/tmp/pb/case.sh"
RESAMPLES = 4000

Runner = Callable[[str, str], str]


class CaseFailed(Exception):
    """A case wrote no measurement: the script failed, timed out, or printed the wrong shape."""


@dataclass(frozen=True)
class Measurement:
    milliseconds: float
    digest: str
    temperature_millicelsius: int
    throttle: str


@dataclass(frozen=True)
class CaseVerdict:
    case: str
    medians: dict[str, float]
    intervals: dict[str, tuple[float, float]]
    proven: dict[str, bool]
    digests_equal: bool


def parse_measurement(line: str) -> Measurement:
    """Reads `<ms> <digest> <millidegrees> <full|throttled>`, the only line a case prints.

    `parse_measurement("12 ab12 30000 full")` is one run of one case.
    """
    parts = line.strip().split()
    if len(parts) != 4:
        raise CaseFailed(f"expected '<ms> <digest> <millidegrees> <full|throttled>'; got {line!r}")
    try:
        milliseconds = float(parts[0])
        temperature = int(parts[2])
    except ValueError as error:
        raise CaseFailed(f"expected numeric milliseconds and millidegrees; got {line!r}") from error
    if milliseconds <= 0:
        raise CaseFailed(f"expected a positive duration; got {line!r}")
    if parts[3] not in ("full", "throttled"):
        raise CaseFailed(f"expected 'full' or 'throttled'; got {line!r}")
    return Measurement(milliseconds, parts[1], temperature, parts[3])


def interleaved_rounds(
    variants: Sequence[str],
    cases: Sequence[str],
    rounds: int,
    rng: random.Random,
) -> list[list[tuple[str, str]]]:
    """One shuffled job list per round, each holding every variant and case exactly once."""
    jobs = [(variant, case) for variant in variants for case in cases]
    plan: list[list[tuple[str, str]]] = []
    for _ in range(rounds):
        shuffled = list(jobs)
        rng.shuffle(shuffled)
        plan.append(shuffled)
    return plan


def bootstrap_speedup_interval(
    base: Sequence[float],
    candidate: Sequence[float],
    rng: random.Random,
    resamples: int = RESAMPLES,
) -> tuple[float, float]:
    """The median speedup `base / candidate` and a bootstrap 95 % interval around it."""
    if not base or not candidate:
        raise CaseFailed(f"need at least one sample of each variant; got {len(base)} and {len(candidate)}")
    ratios: list[float] = []
    for _ in range(resamples):
        base_median = statistics.median(rng.choices(base, k=len(base)))
        candidate_median = statistics.median(rng.choices(candidate, k=len(candidate)))
        if candidate_median <= 0:
            raise CaseFailed(f"expected a positive candidate median; got {candidate_median}")
        ratios.append(base_median / candidate_median)
    ratios.sort()
    return ratios[int(0.025 * resamples)], ratios[int(0.975 * resamples) - 1]


def proven_faster(interval: tuple[float, float]) -> bool:
    """Whether the whole interval clears 1.0, which is the harness's only 'faster'."""
    return interval[0] > 1.0


def collect(
    runner: Runner,
    variants: Sequence[str],
    cases: Sequence[str],
    rounds: int,
    warmup: int,
    rng: random.Random,
    progress: Callable[[int, int], None] | None = None,
) -> dict[tuple[str, str], list[Measurement]]:
    """Runs the interleaved plan, keeping `rounds` samples per pair and discarding the warm-up."""
    samples: dict[tuple[str, str], list[Measurement]] = {(v, c): [] for v in variants for c in cases}
    plan = interleaved_rounds(variants, cases, rounds + warmup, rng)
    for index, jobs in enumerate(plan):
        for variant, case in jobs:
            measurement = parse_measurement(runner(variant, case))
            if index >= warmup:
                samples[variant, case].append(measurement)
        if progress is not None:
            progress(index + 1, len(plan))
    return samples


def summarize(
    samples: dict[tuple[str, str], list[Measurement]],
    variants: Sequence[str],
    cases: Sequence[str],
) -> list[CaseVerdict]:
    """Per case: each variant's median, the speedups against the first, and whether outputs match."""
    base = variants[0]
    verdicts: list[CaseVerdict] = []
    for case in cases:
        durations = {variant: [m.milliseconds for m in samples[variant, case]] for variant in variants}
        medians = {variant: statistics.median(durations[variant]) for variant in variants}
        digests = {variant: {m.digest for m in samples[variant, case]} for variant in variants}
        intervals = {
            variant: bootstrap_speedup_interval(durations[base], durations[variant], random.Random(0))
            for variant in variants[1:]
        }
        verdicts.append(
            CaseVerdict(
                case=case,
                medians=medians,
                intervals=intervals,
                proven={variant: proven_faster(intervals[variant]) for variant in variants[1:]},
                digests_equal=len(set().union(*digests.values())) == 1,
            )
        )
    return verdicts


@dataclass(frozen=True)
class DeviceRunner:
    """Runs one case on the tablet through the pushed case script."""

    serial: str
    adb: str = "adb"

    def __call__(self, variant: str, case: str) -> str:
        result = subprocess.run(
            [self.adb, "-s", self.serial, "shell", CASE_SCRIPT, variant, case],
            check=False,
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            raise CaseFailed(f"{variant}/{case} failed: {result.stdout.strip()} {result.stderr.strip()}")
        return result.stdout


def print_report(
    verdicts: Iterable[CaseVerdict],
    samples: dict[tuple[str, str], list[Measurement]],
    variants: Sequence[str],
) -> None:
    """The table the commit body pastes: medians, speedups, intervals, hashes and heat."""
    print("case\tvariant\tmedian_ms\tspeedup\tci_low\tci_high\tproven\thashes_match")
    for verdict in verdicts:
        for variant in variants:
            if variant == variants[0]:
                speedup = low = high = "-"
                proven = "-"
            else:
                speedup = f"{verdict.medians[variants[0]] / verdict.medians[variant]:.3f}"
                low, high = (f"{bound:.3f}" for bound in verdict.intervals[variant])
                proven = "yes" if verdict.proven[variant] else "no"
            print(
                f"{verdict.case}\t{variant}\t{verdict.medians[variant]:.1f}\t{speedup}\t{low}\t{high}\t"
                f"{proven}\t{verdict.digests_equal}"
            )
    for variant in variants:
        heat = [
            (measurement.temperature_millicelsius, measurement.throttle)
            for (name, _), runs in samples.items()
            if name == variant
            for measurement in runs
        ]
        throttled = sum(1 for _, throttle in heat if throttle == "throttled")
        print(
            f"heat\t{variant}\tmax_millidegrees={max(temperature for temperature, _ in heat)}"
            f"\tthrottled_runs={throttled}",
            file=sys.stderr,
        )


def write_samples(path: str, samples: dict[tuple[str, str], list[Measurement]]) -> None:
    """Writes every run, so a later reader can recompute the table rather than trust it."""
    with open(path, "w", encoding="utf-8") as handle:
        handle.write("case\tvariant\tround\tms\tdigest\ttemperature_millicelsius\tthrottle\n")
        for (variant, case), runs in samples.items():
            for index, measurement in enumerate(runs):
                handle.write(
                    f"{case}\t{variant}\t{index}\t{measurement.milliseconds}\t{measurement.digest}\t"
                    f"{measurement.temperature_millicelsius}\t{measurement.throttle}\n"
                )


def main(argv: Sequence[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0] if __doc__ else "")
    parser.add_argument("--variants", required=True, help="comma-separated; the first is the baseline")
    parser.add_argument("--cases", default=",".join(CASES))
    parser.add_argument("--rounds", type=int, default=5)
    parser.add_argument("--warmup", type=int, default=1)
    parser.add_argument("--seed", type=int, default=0)
    parser.add_argument("--out", help="write every run as TSV")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""))
    arguments = parser.parse_args(argv)
    if not arguments.serial:
        parser.error("name the tablet with --serial or ANDROID_SERIAL; two devices are often attached")
    variants = [name.strip() for name in arguments.variants.split(",") if name.strip()]
    cases = [name.strip() for name in arguments.cases.split(",") if name.strip()]
    if len(variants) < 2:
        parser.error("give at least two variants; the first is the baseline")

    def progress(done: int, total: int) -> None:
        print(f"round {done}/{total}", file=sys.stderr)

    samples = collect(
        DeviceRunner(arguments.serial),
        variants,
        cases,
        rounds=arguments.rounds,
        warmup=arguments.warmup,
        rng=random.Random(arguments.seed),
        progress=progress,
    )
    verdicts = summarize(samples, variants, cases)
    print_report(verdicts, samples, variants)
    if arguments.out:
        write_samples(arguments.out, samples)
    return 1 if any(not verdict.digests_equal for verdict in verdicts) else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
