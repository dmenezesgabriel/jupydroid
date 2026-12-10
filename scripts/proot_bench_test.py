"""Tests for proot_bench: the part that turns variant runs into a verdict.

The device is replaced by a runner callable, so every rule the harness must hold - a seeded
interleave, the median and interval, the matching digests, the warm-up being discarded - is a
JVM-free test.
"""

from __future__ import annotations

import random
import unittest

import proot_bench


def line(milliseconds: float, digest: str = "d0", temperature: int = 30000, throttle: str = "full") -> str:
    return f"{milliseconds} {digest} {temperature} {throttle}"


class ParseMeasurementTest(unittest.TestCase):
    def test_reads_the_four_fields_the_case_script_writes(self) -> None:
        measurement = proot_bench.parse_measurement("1234 abcd 38100 throttled")

        self.assertEqual(1234.0, measurement.milliseconds)
        self.assertEqual("abcd", measurement.digest)
        self.assertEqual(38100, measurement.temperature_millicelsius)
        self.assertEqual("throttled", measurement.throttle)

    def test_rejects_a_failed_case(self) -> None:
        with self.assertRaises(proot_bench.CaseFailed):
            proot_bench.parse_measurement("FAIL the kernel never answered")

    def test_rejects_a_line_missing_a_field(self) -> None:
        with self.assertRaises(proot_bench.CaseFailed):
            proot_bench.parse_measurement("1234 abcd 38100")


class InterleaveTest(unittest.TestCase):
    def test_every_variant_and_case_runs_once_per_round(self) -> None:
        rounds = proot_bench.interleaved_rounds(["a", "b"], ["x", "y"], 3, random.Random(1))

        self.assertEqual(3, len(rounds))
        for jobs in rounds:
            self.assertEqual({("a", "x"), ("a", "y"), ("b", "x"), ("b", "y")}, set(jobs))
            self.assertEqual(4, len(jobs))

    def test_the_seed_makes_the_order_reproducible(self) -> None:
        first = proot_bench.interleaved_rounds(["a", "b"], ["x", "y"], 2, random.Random(7))
        second = proot_bench.interleaved_rounds(["a", "b"], ["x", "y"], 2, random.Random(7))

        self.assertEqual(first, second)


class CollectTest(unittest.TestCase):
    def test_the_warm_up_round_is_discarded_but_run(self) -> None:
        calls: list[tuple[str, str]] = []

        def runner(variant: str, case: str) -> str:
            calls.append((variant, case))
            return line(10)

        samples = proot_bench.collect(runner, ["a"], ["x"], rounds=3, warmup=1, rng=random.Random(1))

        self.assertEqual(4, len(calls))
        self.assertEqual(3, len(samples["a", "x"]))


class IntervalTest(unittest.TestCase):
    def test_identical_variants_leave_one_inside_the_interval(self) -> None:
        interval = proot_bench.bootstrap_speedup_interval([10.0] * 8, [10.0] * 8, random.Random(3))

        self.assertLessEqual(interval[0], 1.0)
        self.assertGreaterEqual(interval[1], 1.0)
        self.assertFalse(proot_bench.proven_faster(interval))

    def test_a_halved_time_clears_one(self) -> None:
        interval = proot_bench.bootstrap_speedup_interval([10.0] * 8, [5.0] * 8, random.Random(3))

        self.assertGreater(interval[0], 1.0)
        self.assertTrue(proot_bench.proven_faster(interval))


class SummaryTest(unittest.TestCase):
    def _samples(
        self,
        base: list[float],
        candidate: list[float],
        base_digest: str = "d0",
        candidate_digest: str = "d0",
    ) -> dict[tuple[str, str], list[proot_bench.Measurement]]:
        return {
            ("shipped", "case"): [proot_bench.Measurement(ms, base_digest, 30000, "full") for ms in base],
            ("candidate", "case"): [proot_bench.Measurement(ms, candidate_digest, 31000, "full") for ms in candidate],
        }

    def test_a_case_names_the_speedup_and_its_interval(self) -> None:
        verdicts = proot_bench.summarize(self._samples([10.0] * 8, [5.0] * 8), ["shipped", "candidate"], ["case"])

        verdict = verdicts[0]
        self.assertEqual(10.0, verdict.medians["shipped"])
        self.assertEqual(5.0, verdict.medians["candidate"])
        self.assertTrue(verdict.proven["candidate"])
        self.assertTrue(verdict.digests_equal)

    def test_a_differing_digest_is_a_correctness_failure(self) -> None:
        verdicts = proot_bench.summarize(self._samples([10.0], [10.0], "d0", "d1"), ["shipped", "candidate"], ["case"])

        self.assertFalse(verdicts[0].digests_equal)


if __name__ == "__main__":
    unittest.main()
