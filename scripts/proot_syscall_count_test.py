"""Tests for proot_syscall_count: what a preloaded fast lane could take off a proot run.

The device is replaced by a dict and a number, so every rule the ceiling rests on - which trapped
syscalls a library could answer itself, the median a case is read from, the arithmetic of the
ceiling and the verdict - is a host-side test.
"""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import proot_syscall_count


class ParseCountsTest(unittest.TestCase):
    def test_reads_the_numbers_and_the_split_openat(self) -> None:
        counts = proot_syscall_count.parse_counts("79 120\nopenat-ro 40\nopenat-mutating 7\n291 3\n")

        self.assertEqual({"79": 120, "openat-ro": 40, "openat-mutating": 7, "291": 3}, counts)

    def test_sums_the_dumps_of_several_runs(self) -> None:
        counts = proot_syscall_count.parse_counts("79 10\n79 5\n")

        self.assertEqual({"79": 15}, counts)

    def test_rejects_a_line_that_is_not_a_pair(self) -> None:
        with self.assertRaisesRegex(proot_syscall_count.CountFailed, "79"):
            proot_syscall_count.parse_counts("79\n")

    def test_rejects_a_count_that_is_not_a_number(self) -> None:
        with self.assertRaisesRegex(proot_syscall_count.CountFailed, "many"):
            proot_syscall_count.parse_counts("79 many\n")


class AddressableTest(unittest.TestCase):
    def test_keeps_only_what_a_library_could_answer(self) -> None:
        counts = {"79": 10, "openat-ro": 4, "openat-mutating": 9, "57": 90, "221": 2}

        answerable = proot_syscall_count.addressable(counts)

        self.assertEqual({"newfstatat": 10, "openat-ro": 4}, answerable)

    def test_one_line_per_name_and_number(self) -> None:
        counts = {"8": 5, "291": 6, "48": 1}

        answerable = proot_syscall_count.addressable(counts)

        self.assertEqual({"getxattr": 5, "statx": 6, "faccessat": 1}, answerable)


class CeilingTest(unittest.TestCase):
    def test_the_tree_listing_a_fast_lane_could_halve(self) -> None:
        ceiling = proot_syscall_count.ceiling(3490.0, answerable=49000, per_call_microseconds=34.0)

        self.assertAlmostEqual(1.911, ceiling, places=2)

    def test_a_bound_that_spends_the_whole_case_is_capped_at_the_case(self) -> None:
        self.assertAlmostEqual(50.0, proot_syscall_count.ceiling(100.0, answerable=5000, per_call_microseconds=34.0))

    def test_calls_that_are_not_positive_are_refused(self) -> None:
        with self.assertRaisesRegex(proot_syscall_count.CountFailed, "0"):
            proot_syscall_count.saved_milliseconds(0, 0.0)


class MediansTest(unittest.TestCase):
    TABLE = (
        "case\tvariant\tround\tms\tdigest\ttemperature_millicelsius\tthrottle\n"
        "warm-boot\tshipped\t0\t6000\td0\t30000\tfull\n"
        "warm-boot\tshipped\t1\t5000\td0\t30000\tfull\n"
        "warm-boot\tcopy\t0\t9000\td0\t30000\tfull\n"
        "stat-loop\tshipped\t0\t170\td0\t30000\tfull\n"
    )

    def test_reads_one_variant_and_one_case(self) -> None:
        medians = proot_syscall_count.medians(self.TABLE, "shipped")

        self.assertEqual({"warm-boot": 5500.0, "stat-loop": 170.0}, medians)

    def test_an_absent_variant_is_named(self) -> None:
        with self.assertRaisesRegex(proot_syscall_count.CountFailed, "pinned"):
            proot_syscall_count.medians(self.TABLE, "pinned")


class PerCallTest(unittest.TestCase):
    def test_five_thousand_calls_in_one_hundred_and_seventy_milliseconds(self) -> None:
        self.assertAlmostEqual(34.0, proot_syscall_count.per_call_microseconds(170.0, 5000))


class VerdictTest(unittest.TestCase):
    PERSON_FACING = ("warm-boot", "kernel-first-reply", "import-pandas", "pip-wheel")

    def test_a_bound_under_the_gate_everywhere_rejects(self) -> None:
        ceilings = {
            "warm-boot": 1.05,
            "kernel-first-reply": 1.06,
            "import-pandas": 1.07,
            "pip-wheel": 1.02,
            "ls-lR": 1.9,
        }

        verdict = proot_syscall_count.verdict(ceilings, self.PERSON_FACING, gate=1.15)

        self.assertFalse(verdict.adopt)
        self.assertEqual("ls-lR", verdict.widest_case)

    def test_one_person_facing_case_over_the_gate_earns_a_prototype(self) -> None:
        ceilings = {"warm-boot": 1.4, "kernel-first-reply": 1.06, "import-pandas": 1.07, "pip-wheel": 1.02}

        verdict = proot_syscall_count.verdict(ceilings, self.PERSON_FACING, gate=1.15)

        self.assertTrue(verdict.adopt)
        self.assertEqual("warm-boot", verdict.widest_case)


class ReportTest(unittest.TestCase):
    def test_the_table_holds_the_case_the_calls_and_the_bound(self) -> None:
        rows = [
            proot_syscall_count.CaseCeiling(case="ls-lR", median_ms=3490.0, answerable=49000, ceiling=1.911),
        ]

        report = proot_syscall_count.render(rows, per_call_microseconds=34.0)

        self.assertIn("ls-lR", report)
        self.assertIn("49000", report)
        self.assertIn("1.911", report)
        self.assertIn("34.0", report)


class EndToEndTest(unittest.TestCase):
    def test_counts_and_a_bench_table_become_a_decision(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            counts = Path(directory) / "counts"
            counts.mkdir()
            dumped = {"warm-boot": 14000, "kernel-first-reply": 3000, "import-pandas": 3000, "pip-wheel": 1500}
            for case, calls in dumped.items():
                (counts / f"{case}.counts").write_text(f"79 {calls}\n")
            (counts / "ls-lR.counts").write_text("79 24000\n12 23000\n")
            bench = Path(directory) / "bench.tsv"
            bench.write_text(
                "case\tvariant\tround\tms\tdigest\ttemperature_millicelsius\tthrottle\n"
                "warm-boot\tshipped\t0\t5573\td0\t30000\tfull\n"
                "kernel-first-reply\tshipped\t0\t2809\td0\t30000\tfull\n"
                "import-pandas\tshipped\t0\t1430\td0\t30000\tfull\n"
                "pip-wheel\tshipped\t0\t1530\td0\t30000\tfull\n"
                "ls-lR\tshipped\t0\t3490\td0\t30000\tfull\n"
                "stat-loop\tshipped\t0\t170\td0\t30000\tfull\n"
            )

            report = proot_syscall_count.measure(counts, bench, "shipped", stat_loop_calls=5000)

        self.assertAlmostEqual(34.0, report.per_call_microseconds)
        self.assertGreater(report.ceilings["ls-lR"], report.ceilings["warm-boot"])
        self.assertFalse(report.decision.adopt)


if __name__ == "__main__":
    unittest.main()
