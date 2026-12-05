#!/usr/bin/env python3
"""Pins `footprint_cold_path_report.py` on a cold-path driver's run directories."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from footprint_cold_path_report import main, report, run_of

LAUNCH = """\
Starting: Intent {{ cmp=com.jupydroid.app/.MainActivity }}
Status: ok
LaunchState: COLD
Activity: com.jupydroid.app/.MainActivity
TotalTime: {total}
WaitTime: {wait}
Complete
"""

MEMINFO = """\
** MEMINFO in pid {pid} [com.jupydroid.app] **
           TOTAL PSS: {pss}            TOTAL RSS: {rss}       TOTAL SWAP PSS: 0

 App Summary
           Java Heap:        1
         Native Heap:        2
                Code:        3
               Stack:        4
            Graphics:        5
       Private Other:        6
              System:        7

 Objects
               Views: {views}         ViewRootImpl:        1
         AppContexts: {contexts}           Activities:        1
              Assets:        0        AssetManagers:        0
       Local Binders:        0        Proxy Binders:        0
       Parcel memory:        0         Parcel count:        0
    Death Recipients:        0             WebViews:        0
"""

DISKSTATS = """\
Package Names: ["com.example.one","com.jupydroid.app"]
App Sizes: [10,20]
App Data Sizes: [30,{data}]
Cache Sizes: [1,2]
"""

#: The emulator's `dumpsys diskstats`: totals only, no per-package arrays.
DISKSTATS_SUMMARY = """\
Latency: 14ms [512B Data Write]
Recent Disk Write Speed (kB/s) = 54997
Data-Free: 4493148K / 6082144K total = 73% free
Cache-Free: 4493148K / 6082144K total = 73% free
"""


def _run(
    root: pathlib.Path,
    name: str,
    total: int,
    wait: int,
    pss: int,
    views: int,
    contexts: int,
    data: int,
    with_storage: bool = True,
) -> pathlib.Path:
    run = root / name
    run.mkdir()
    (run / "am-start.txt").write_text(LAUNCH.format(total=total, wait=wait), encoding="utf-8")
    (run / "meminfo.txt").write_text(
        MEMINFO.format(pid=100, pss=pss, rss=pss * 2, views=views, contexts=contexts), encoding="utf-8"
    )
    diskstats = DISKSTATS.format(data=data) if with_storage else DISKSTATS_SUMMARY
    (run / "diskstats.txt").write_text(diskstats, encoding="utf-8")
    (run / "apk-bytes.txt").write_text("242079232\n", encoding="utf-8")
    return run


class RunTest(unittest.TestCase):
    def test_one_run_reads_its_three_files_and_its_apk_size(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = _run(pathlib.Path(tmp), "run-1", 701, 751, 85860, 9, 6, 50)
            measured = run_of(run)
        self.assertEqual(
            ("run-1", 701, 85860, 9, 6),
            (
                measured.label,
                measured.launch.total_ms,
                measured.memory.pss_kb,
                measured.memory.objects.views,
                measured.memory.objects.app_contexts,
            ),
        )
        self.assertIsNotNone(measured.storage)
        self.assertEqual(50, measured.storage.data_bytes)  # type: ignore[union-attr]
        self.assertEqual(242079232, measured.apk_bytes)

    def test_a_device_without_package_arrays_has_no_storage_reading(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = _run(pathlib.Path(tmp), "run-1", 701, 751, 85860, 9, 6, 50, with_storage=False)
            measured = run_of(run)
        self.assertIsNone(measured.storage)

    def test_a_missing_meminfo_names_the_path(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            run = _run(pathlib.Path(tmp), "run-1", 701, 751, 85860, 9, 6, 50)
            (run / "meminfo.txt").unlink()
            with self.assertRaises(ValueError) as caught:
                run_of(run)
        self.assertIn("meminfo.txt", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_run_and_a_median_of_the_launch_and_pss(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            _run(root, "run-1", 701, 751, 85860, 9, 6, 50)
            _run(root, "run-2", 900, 950, 90000, 11, 7, 60)
            output = report(root)
        self.assertIn("run-1", output)
        self.assertIn("run-2", output)
        self.assertIn("701", output)
        self.assertIn("900", output)
        self.assertIn("800.5", output)
        self.assertIn("87930.0", output)
        self.assertIn("242.1", output)

    def test_a_device_without_package_arrays_reads_storage_as_na(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            _run(root, "run-1", 701, 751, 85860, 9, 6, 50, with_storage=False)
            output = report(root)
        self.assertIn("n/a", output)
        self.assertIn("Package Names", output)

    def test_a_root_with_no_run_directory_names_what_it_expected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError) as caught:
                report(pathlib.Path(tmp))
        self.assertIn("run-*", str(caught.exception))


class MainTest(unittest.TestCase):
    def test_main_prints_the_report_for_its_root(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            _run(pathlib.Path(tmp), "run-1", 701, 751, 85860, 9, 6, 50)
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([tmp])
        self.assertEqual(0, status)
        self.assertIn("run-1", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
