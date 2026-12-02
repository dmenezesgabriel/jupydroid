#!/usr/bin/env python3
"""Pins `footprint_notebook_report.py` on a notebook driver's cycle directories."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from footprint_notebook_report import main, report, state_of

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

GFXINFO = """\
** Graphics info for pid {pid} [com.jupydroid.app] **

Total frames rendered: {frames}
Janky frames: {janky} ({janky_percent}%)
50th percentile: {p50}ms
90th percentile: {p90}ms
95th percentile: {p95}ms
99th percentile: {p99}ms
Number Missed Vsync: 0
Number High input latency: 0
Number Slow UI thread: 0
Number Slow bitmap uploads: 0
Number Slow issue draw commands: 0
Number Frame deadline missed: {deadline}
"""

STAT = "334 (com.jupydroid.app) S 1 2 3 4 5 6 7 8 9 10 {utime} {stime} 0 0\n"


def write_state(
    directory: pathlib.Path,
    *,
    pss: int = 85_000,
    frames: int = 10,
    janky_percent: float = 10.0,
    utime: int = 10,
    stime: int = 5,
    elapsed: float = 1.0,
) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "meminfo.txt").write_text(
        MEMINFO.format(pid=334, pss=pss, rss=pss + 40_000, views=9, contexts=6), encoding="utf-8"
    )
    (directory / "gfxinfo.txt").write_text(
        GFXINFO.format(
            pid=334,
            frames=frames,
            janky=int(frames * janky_percent / 100),
            janky_percent=f"{janky_percent:.2f}",
            p50=4950 if frames == 0 else 8,
            p90=4950 if frames == 0 else 22,
            p95=4950 if frames == 0 else 25,
            p99=4950 if frames == 0 else 40,
            deadline=int(frames * janky_percent / 100),
        ),
        encoding="utf-8",
    )
    (directory / "cpu-before.stat").write_text(STAT.format(utime=0, stime=0), encoding="utf-8")
    (directory / "cpu-after.stat").write_text(STAT.format(utime=utime, stime=stime), encoding="utf-8")
    (directory / "cpu-elapsed.txt").write_text(f"{elapsed}\n", encoding="utf-8")
    (directory / "cpu-clock-ticks.txt").write_text("100\n", encoding="utf-8")


class StateTest(unittest.TestCase):
    def test_one_state_directory_is_memory_frames_and_cpu(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "01-open"
            write_state(state, pss=100_000, frames=20, janky_percent=25.0, utime=30, stime=10, elapsed=2.0)
            measured = state_of(state)
        self.assertEqual(
            ("01-open", 100_000, 20, 25.0),
            (measured.label, measured.memory.pss_kb, measured.frames.frames, measured.frames.janky_percent),
        )
        self.assertEqual((400.0, 20.0), (measured.cpu.total_ms, measured.cpu.percent))

    def test_a_state_missing_its_gfxinfo_names_the_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "02-scroll"
            write_state(state)
            (state / "gfxinfo.txt").unlink()
            with self.assertRaises(ValueError) as caught:
                state_of(state)
        self.assertIn("gfxinfo.txt", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_states_are_reported_with_the_median_across_cycles(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_state(root / "cycle-1" / "01-open", pss=100_000, frames=10)
            write_state(root / "cycle-2" / "01-open", pss=110_000, frames=30)
            write_state(root / "cycle-1" / "02-scroll", pss=105_000, frames=40)
            write_state(root / "cycle-2" / "02-scroll", pss=115_000, frames=60)
            output = report(root)
        self.assertIn("01-open", output)
        self.assertIn("02-scroll", output)
        self.assertIn("105000", output)  # the median PSS of the open state
        self.assertIn("50", output)  # the median frames of the scroll state
        self.assertEqual(1, output.count("01-open"))

    def test_a_state_with_no_frames_reports_the_percentiles_as_not_applicable(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_state(root / "cycle-1" / "06-idle", frames=0)
            output = report(root)
        self.assertIn("06-idle", output)
        self.assertIn("n/a", output)
        self.assertNotIn("4950", output)

    def test_a_missing_cycle_directory_names_the_root(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError) as caught:
                report(pathlib.Path(tmp))
        self.assertIn("cycle-*", str(caught.exception))


class MainTest(unittest.TestCase):
    def test_main_prints_the_table_for_the_root_it_is_given(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_state(root / "cycle-1" / "01-open", pss=85_000)
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(root)])
        self.assertEqual(0, status)
        self.assertIn("01-open", captured.getvalue())
        self.assertIn("85000", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
