#!/usr/bin/env python3
"""Pins `read_am_start.py` on the `am start -W` output it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_am_start import launch_of, main, report

COLD = """\
Stopping: com.jupydroid.app
Starting: Intent { cmp=com.jupydroid.app/.MainActivity }
Status: ok
LaunchState: COLD
Activity: com.jupydroid.app/.MainActivity
TotalTime: 701
WaitTime: 751
Complete
"""

WARM = (
    COLD.replace("LaunchState: COLD", "LaunchState: WARM")
    .replace("TotalTime: 701", "TotalTime: 420")
    .replace("WaitTime: 751", "WaitTime: 430")
)


class ParseTest(unittest.TestCase):
    def test_a_cold_launch_reads_its_state_and_both_times(self) -> None:
        launch = launch_of(COLD)
        self.assertEqual(("COLD", 701, 751), (launch.state, launch.total_ms, launch.wait_ms))
        self.assertTrue(launch.cold)

    def test_a_warm_launch_is_not_cold(self) -> None:
        self.assertFalse(launch_of(WARM).cold)

    def test_the_activity_and_status_are_kept(self) -> None:
        launch = launch_of(COLD)
        self.assertEqual(("ok", "com.jupydroid.app/.MainActivity"), (launch.status, launch.activity))

    def test_a_missing_total_time_names_the_line_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            launch_of(COLD.replace("TotalTime: 701\n", ""))
        self.assertIn("TotalTime: <milliseconds>", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_run_and_a_median_row(self) -> None:
        output = report([("run-1", launch_of(COLD)), ("run-2", launch_of(WARM))])
        self.assertIn("run-1", output)
        self.assertIn("701", output)
        self.assertIn("420", output)
        self.assertIn("median", output)
        self.assertIn("560.5", output)

    def test_a_single_run_has_no_median(self) -> None:
        output = report([("run-1", launch_of(COLD))])
        self.assertNotIn("median", output)


class MainTest(unittest.TestCase):
    def test_main_labels_each_file_by_its_run_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = pathlib.Path(tmp) / "run-1"
            run.mkdir()
            (run / "am-start.txt").write_text(COLD, encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(run / "am-start.txt")])
        self.assertEqual(0, status)
        self.assertIn("run-1", captured.getvalue())
        self.assertIn("701", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
