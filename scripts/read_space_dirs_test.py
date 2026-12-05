#!/usr/bin/env python3
"""Pins `read_space_dirs.py` on the cell output and `dumpsys diskstats` it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_space_dirs import dirs_of, group_of, main, report

DIRS_OUTPUT = """\
SPACE-DIRS 6
488123\t/usr
123456\t/home/jupydroid
5000\t/pkgs
2048\t/run
1024\t/tmp
0\t/dev-shm
SPACE-DIRS-END
"""

DISKSTATS = """\
Package Names: ["com.example.one","com.jupydroid.app"]
App Sizes: [10,10000000]
App Data Sizes: [20,1000000000]
Cache Sizes: [30,1000000]
"""

NO_PACKAGES = """\
Data-Free: 100K / 200K total = 50% free
Cache-Free: 100K / 200K total = 50% free
"""


class ParseTest(unittest.TestCase):
    def test_every_du_line_is_read_largest_first(self) -> None:
        dirs = dirs_of(DIRS_OUTPUT)
        self.assertEqual(
            ["/usr", "/home/jupydroid", "/pkgs", "/run", "/tmp", "/dev-shm"],
            [entry.path for entry in dirs],
        )
        self.assertEqual(488123, dirs[0].kib)

    def test_a_path_is_grouped_by_what_the_app_provisions(self) -> None:
        self.assertEqual("space", group_of("/home/jupydroid"))
        self.assertEqual("space", group_of("/pkgs"))
        self.assertEqual("image", group_of("/usr"))
        self.assertEqual("image", group_of("/opt"))

    def test_the_announced_count_is_required(self) -> None:
        with self.assertRaises(ValueError) as caught:
            dirs_of(DIRS_OUTPUT.replace("SPACE-DIRS 6", "SPACE-DIRS 7"))
        self.assertIn("7", str(caught.exception))
        self.assertIn("6", str(caught.exception))

    def test_a_missing_end_marker_is_named(self) -> None:
        with self.assertRaises(ValueError) as caught:
            dirs_of(DIRS_OUTPUT.replace("SPACE-DIRS-END\n", ""))
        self.assertIn("SPACE-DIRS-END", str(caught.exception))

    def test_a_line_that_is_neither_a_reading_nor_the_end_names_itself(self) -> None:
        with self.assertRaises(ValueError) as caught:
            dirs_of(DIRS_OUTPUT.replace("5000\t/pkgs", "five thousand /pkgs"))
        self.assertIn("five thousand /pkgs", str(caught.exception))

    def test_a_missing_start_marker_names_the_shape_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            dirs_of("488123\t/usr\nSPACE-DIRS-END\n")
        self.assertIn("SPACE-DIRS", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_the_table_subtotals_the_space_and_the_image(self) -> None:
        output = report(dirs_of(DIRS_OUTPUT))
        self.assertIn("space", output)
        self.assertIn("/home/jupydroid", output)
        self.assertIn("image", output)
        self.assertIn("634.5", output)

    def test_the_app_split_sits_beside_the_tree(self) -> None:
        output = report(dirs_of(DIRS_OUTPUT), storage_of_fixture())
        self.assertIn("1000.0", output)
        self.assertIn("365.5", output)
        self.assertIn("platform - tree", output)

    def test_the_difference_is_signed_when_the_platform_reports_less_than_the_tree(self) -> None:
        from read_app_storage import storage_of

        storage = storage_of(DISKSTATS.replace("App Data Sizes: [20,1000000000]", "App Data Sizes: [20,500000000]"))
        self.assertIn("-134.5", report(dirs_of(DIRS_OUTPUT), storage))

    def test_a_device_without_package_arrays_reads_n_a(self) -> None:
        from read_app_storage import StorageUnavailable, storage_of

        with self.assertRaises(StorageUnavailable):
            storage_of(NO_PACKAGES)
        self.assertIn("n/a", report(dirs_of(DIRS_OUTPUT), None))


def storage_of_fixture():
    from read_app_storage import storage_of

    return storage_of(DISKSTATS)


class MainTest(unittest.TestCase):
    def test_main_reads_the_two_files_beside_each_other(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            (directory / "space-dirs.txt").write_text(DIRS_OUTPUT, encoding="utf-8")
            (directory / "diskstats.txt").write_text(DISKSTATS, encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(directory / "space-dirs.txt"), "--diskstats", str(directory / "diskstats.txt")])
        self.assertEqual(0, status)
        self.assertIn("365.5", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
