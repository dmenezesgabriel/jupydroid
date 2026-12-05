#!/usr/bin/env python3
"""Pins `read_app_cpu.py` on the `/proc/<pid>/stat` snapshots it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_app_cpu import cpu_between, main, report, sample_of, ticks_of

#: `/proc/<pid>/stat`, one real shape from the tablet (fields after the command name only).
IDLE = "334 (m.jupydroid.app) S 1980 1980 0 0 -1 4194624 27457 20811 516 1 23 20 122 93 10 -10 28 0 0\n"
BUSY = IDLE.replace(" 23 20 ", " 63 40 ")


class TicksTest(unittest.TestCase):
    def test_the_user_and_system_ticks_are_fields_fourteen_and_fifteen(self) -> None:
        self.assertEqual((23, 20), (ticks_of(IDLE).user, ticks_of(IDLE).system))

    def test_a_command_name_with_spaces_and_parentheses_is_skipped_whole(self) -> None:
        line = "9 (a (b) c) S 1 2 3 4 5 6 7 8 9 10 11 12"
        self.assertEqual((11, 12), (ticks_of(line).user, ticks_of(line).system))

    def test_a_truncated_line_names_the_fields_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            ticks_of("334 (com.jupydroid.app) S 1 2 3")
        self.assertIn("utime", str(caught.exception))
        self.assertIn("15 fields", str(caught.exception))

    def test_a_line_without_a_command_name_names_the_shape(self) -> None:
        with self.assertRaises(ValueError) as caught:
            ticks_of("334 com.jupydroid.app")
        self.assertIn("(command name)", str(caught.exception))


class CpuBetweenTest(unittest.TestCase):
    def test_two_snapshots_and_an_interval_become_user_system_and_total(self) -> None:
        sample = cpu_between(IDLE, BUSY, elapsed_seconds=2.0, clock_ticks=100)
        self.assertEqual((400.0, 200.0, 600.0), (sample.user_ms, sample.system_ms, sample.total_ms))

    def test_the_share_of_one_core_is_the_share_of_the_interval(self) -> None:
        sample = cpu_between(IDLE, BUSY, elapsed_seconds=2.0, clock_ticks=100)
        self.assertEqual(30.0, sample.percent)

    def test_a_snapshot_taken_before_its_baseline_is_refused(self) -> None:
        with self.assertRaises(ValueError) as caught:
            cpu_between(BUSY, IDLE, elapsed_seconds=2.0, clock_ticks=100)
        self.assertIn("(63, 40)", str(caught.exception))
        self.assertIn("(23, 20)", str(caught.exception))

    def test_an_interval_that_is_not_positive_is_refused(self) -> None:
        with self.assertRaises(ValueError) as caught:
            cpu_between(IDLE, BUSY, elapsed_seconds=0.0, clock_ticks=100)
        self.assertIn("elapsed_seconds", str(caught.exception))


class SampleOfTest(unittest.TestCase):
    def test_a_state_directory_is_one_reading(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "02-scroll"
            state.mkdir()
            (state / "cpu-before.stat").write_text(IDLE, encoding="utf-8")
            (state / "cpu-after.stat").write_text(BUSY, encoding="utf-8")
            (state / "cpu-elapsed.txt").write_text("2.0\n", encoding="utf-8")
            (state / "cpu-clock-ticks.txt").write_text("100\n", encoding="utf-8")
            sample = sample_of(state)
        self.assertEqual(600.0, sample.total_ms)

    def test_a_missing_elapsed_file_names_the_state_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "03-edit"
            state.mkdir()
            (state / "cpu-before.stat").write_text(IDLE, encoding="utf-8")
            (state / "cpu-after.stat").write_text(BUSY, encoding="utf-8")
            (state / "cpu-clock-ticks.txt").write_text("100\n", encoding="utf-8")
            with self.assertRaises(ValueError) as caught:
                sample_of(state)
        self.assertIn("cpu-elapsed.txt", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_state_with_a_median_row(self) -> None:
        first = cpu_between(IDLE, BUSY, elapsed_seconds=2.0, clock_ticks=100)
        second = cpu_between(IDLE, BUSY, elapsed_seconds=1.0, clock_ticks=100)
        output = report([("scroll", 2.0, first), ("edit", 1.0, second)])
        self.assertIn("scroll", output)
        self.assertIn("600.0", output)
        self.assertIn("60.00", output)  # the second sample's share of one core
        self.assertIn("median", output)

    def test_one_reading_has_no_median(self) -> None:
        sample = cpu_between(IDLE, BUSY, elapsed_seconds=2.0, clock_ticks=100)
        self.assertNotIn("median", report([("scroll", 2.0, sample)]))


class MainTest(unittest.TestCase):
    def test_main_reads_one_or_more_state_directories(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            for name, elapsed in (("01-open", "2.0"), ("02-scroll", "1.0")):
                state = pathlib.Path(tmp) / name
                state.mkdir()
                (state / "cpu-before.stat").write_text(IDLE, encoding="utf-8")
                (state / "cpu-after.stat").write_text(BUSY, encoding="utf-8")
                (state / "cpu-elapsed.txt").write_text(elapsed, encoding="utf-8")
                (state / "cpu-clock-ticks.txt").write_text("100\n", encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(pathlib.Path(tmp) / "01-open"), str(pathlib.Path(tmp) / "02-scroll")])
        self.assertEqual(0, status)
        self.assertIn("01-open", captured.getvalue())
        self.assertIn("02-scroll", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
