#!/usr/bin/env python3
"""Pins `read_app_storage.py` on the `dumpsys diskstats` output it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_app_storage import main, report, storage_of

DISKSTATS = """\
Latency: 2ms [512B Data Write]
Recent Disk Write Speed (kB/s) = 9095
Data-Free: 100K / 200K total = 50% free
Cache-Free: 100K / 200K total = 50% free
App Size: 120
App Data Size: 130
App Cache Size: 5
Package Names: ["com.example.one","com.jupydroid.app","com.example.two"]
App Sizes: [10,20,30]
App Data Sizes: [40,50,60]
Cache Sizes: [1,2,3]
"""


class ParseTest(unittest.TestCase):
    def test_the_apps_three_sizes_are_read_by_its_place_in_the_package_list(self) -> None:
        storage = storage_of(DISKSTATS)
        self.assertEqual(
            ("com.jupydroid.app", 20, 50, 2),
            (storage.package, storage.app_bytes, storage.data_bytes, storage.cache_bytes),
        )

    def test_the_total_is_the_three_sizes_added(self) -> None:
        self.assertEqual(72, storage_of(DISKSTATS).total_bytes)

    def test_a_package_that_is_not_listed_names_itself(self) -> None:
        with self.assertRaises(ValueError) as caught:
            storage_of(DISKSTATS, "com.example.absent")
        self.assertIn("com.example.absent", str(caught.exception))
        self.assertIn("3 packages", str(caught.exception))

    def test_a_size_array_of_the_wrong_length_names_both_lengths(self) -> None:
        broken = DISKSTATS.replace("App Sizes: [10,20,30]", "App Sizes: [10,20]")
        with self.assertRaises(ValueError) as caught:
            storage_of(broken)
        self.assertIn("3", str(caught.exception))
        self.assertIn("2", str(caught.exception))

    def test_a_missing_array_names_the_line_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            storage_of(DISKSTATS.replace("App Data Sizes: [40,50,60]\n", ""))
        self.assertIn("App Data Sizes: [<entries>]", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_run_in_megabytes(self) -> None:
        output = report([("run-1", storage_of(DISKSTATS))])
        self.assertIn("run-1", output)
        self.assertIn("0.0", output)
        self.assertIn("MB", output)


class MainTest(unittest.TestCase):
    def test_main_labels_each_file_by_its_run_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = pathlib.Path(tmp) / "run-1"
            run.mkdir()
            (run / "diskstats.txt").write_text(DISKSTATS, encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(run / "diskstats.txt")])
        self.assertEqual(0, status)
        self.assertIn("run-1", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
