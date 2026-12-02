#!/usr/bin/env python3
"""Pins `read_gfxinfo.py` on the `dumpsys gfxinfo` output it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_gfxinfo import frames_of, main, report

TABLET = """\
Applications Graphics Acceleration Info:
Uptime: 1543759787 Realtime: 1802468459

** Graphics info for pid 334 [com.jupydroid.app] **

Stats since: 1542621698766583ns
Total frames rendered: 6
Janky frames: 3 (50.00%)
Janky frames (legacy): 9 (99.00%)
50th percentile: 20ms
90th percentile: 73ms
95th percentile: 73ms
99th percentile: 73ms
Number Missed Vsync: 0
Number High input latency: 2
Number Slow UI thread: 2
Number Slow bitmap uploads: 0
Number Slow issue draw commands: 2
Number Frame deadline missed: 3
Number Frame deadline missed (legacy): 9
HISTOGRAM: 5ms=0 7ms=1 18ms=1 20ms=1 21ms=1 73ms=1 100ms=0
50th gpu percentile: 4ms
90th gpu percentile: 15ms
95th gpu percentile: 15ms
99th gpu percentile: 15ms
Pipeline=Skia (OpenGL)
"""

SCROLLED = (
    TABLET.replace("Total frames rendered: 6", "Total frames rendered: 120")
    .replace("Janky frames: 3 (50.00%)", "Janky frames: 7 (5.83%)")
    .replace("50th percentile: 20ms", "50th percentile: 8ms")
    .replace("90th percentile: 73ms", "90th percentile: 22ms")
    .replace("95th percentile: 73ms", "95th percentile: 25ms")
    .replace("99th percentile: 73ms", "99th percentile: 40ms")
    .replace("Number Frame deadline missed: 3", "Number Frame deadline missed: 7")
)

#: What the platform prints when the process has no frame statistics to report.
NO_VALID_DATA = """\
Applications Graphics Acceleration Info:
Uptime: 1 Realtime: 1

** Graphics info for pid 334 [com.jupydroid.app] **

No valid data
"""


class ParseTest(unittest.TestCase):
    def test_the_frame_summary_is_read(self) -> None:
        frames = frames_of(TABLET)
        self.assertEqual((6, 3, 50.0), (frames.frames, frames.janky_frames, frames.janky_percent))
        self.assertEqual((20, 73, 73, 73), (frames.p50_ms, frames.p90_ms, frames.p95_ms, frames.p99_ms))

    def test_the_cause_counts_are_read(self) -> None:
        frames = frames_of(TABLET)
        self.assertEqual(
            (0, 2, 2, 0, 2, 3),
            (
                frames.missed_vsync,
                frames.high_input_latency,
                frames.slow_ui_thread,
                frames.slow_bitmap_uploads,
                frames.slow_draw_commands,
                frames.deadline_missed,
            ),
        )

    def test_a_legacy_line_never_overrides_the_current_one(self) -> None:
        frames = frames_of(TABLET)
        self.assertEqual((3, 50.0), (frames.janky_frames, frames.janky_percent))
        self.assertEqual(3, frames.deadline_missed)

    def test_a_scrolled_reading_keeps_its_own_numbers(self) -> None:
        frames = frames_of(SCROLLED)
        self.assertEqual((120, 7, 5.83), (frames.frames, frames.janky_frames, frames.janky_percent))
        self.assertEqual(40, frames.p99_ms)

    def test_an_output_with_no_frames_names_what_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            frames_of(NO_VALID_DATA)
        self.assertIn("Total frames rendered", str(caught.exception))

    def test_a_missing_percentile_names_the_line_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            frames_of(TABLET.replace("99th percentile: 73ms\n", ""))
        self.assertIn("99th percentile: <milliseconds>ms", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_one_row_per_reading_and_a_median_row(self) -> None:
        output = report([("open", frames_of(TABLET)), ("scroll", frames_of(SCROLLED))])
        self.assertIn("open", output)
        self.assertIn("scroll", output)
        self.assertIn("120", output)
        self.assertIn("median", output)
        self.assertIn("63", output)  # the median of 6 and 120

    def test_a_single_reading_has_no_median(self) -> None:
        self.assertNotIn("median", report([("open", frames_of(TABLET))]))


class MainTest(unittest.TestCase):
    def test_main_labels_each_file_by_its_state_directory(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "01-open"
            state.mkdir()
            (state / "gfxinfo.txt").write_text(TABLET, encoding="utf-8")
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(state / "gfxinfo.txt")])
        self.assertEqual(0, status)
        self.assertIn("01-open", captured.getvalue())
        self.assertIn("6", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
