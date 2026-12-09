"""Tests for read_cell_frame.py's two readings, on captures built pixel by pixel."""

from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

from PIL import Image
from read_cell_frame import (
    BASELINE_SLACK_PX,
    FrameReading,
    code_editor_bounds,
    main,
    read,
)

PAGE = (18, 19, 20)
CELL = (25, 26, 27)
STROKE = (44, 45, 46)
INK = (200, 200, 200)

FIELD = (40, 10, 180, 70)
DUMP = '<node content-desc="Code editor" bounds="[40,10][180,70]" />'


def capture(path: Path, *, stroke: bool, number_bottom: int, code_bottom: int) -> None:
    """One code cell: page, cell background, an optional frame stroke, a number and some code."""
    image = Image.new("RGB", (200, 90), PAGE)
    left, top, right, bottom = FIELD
    for y in range(top, bottom):
        for x in range(left, right):
            image.putpixel((x, y), CELL)
    if stroke:
        for y in range(top, bottom):
            image.putpixel((left - 8, y), STROKE)
    for y in range(number_bottom - 6, number_bottom + 1):
        for x in range(left + 4, left + 9):
            image.putpixel((x, y), INK)
    for y in range(code_bottom - 6, code_bottom + 1):
        for x in range(left + 40, left + 120):
            image.putpixel((x, y), INK)
    image.save(path)


def multi_line_capture(path: Path, *, code_bottoms: list[int], number_offset: int = 0) -> None:
    """One code cell of several lines: a number and a bar of code on each, one number optionally off."""
    image = Image.new("RGB", (200, 120), PAGE)
    left, top, right, bottom = (40, 10, 180, 110)
    for y in range(top, bottom):
        for x in range(left, right):
            image.putpixel((x, y), CELL)
    for y in range(top, bottom):
        image.putpixel((left - 8, y), STROKE)
    for at, code_bottom in enumerate(code_bottoms):
        offset = number_offset if at == 1 else 0
        for y in range(code_bottom - 6, code_bottom + 1):
            for x in range(left + 4, left + 9):
                image.putpixel((x, y + offset), INK)
            for x in range(left + 40, left + 120):
                image.putpixel((x, y), INK)
    image.save(path)


class CodeEditorBoundsTest(unittest.TestCase):
    def test_the_field_is_found_by_its_accessible_name(self) -> None:
        self.assertEqual((40, 10, 180, 70), code_editor_bounds(DUMP))

    def test_a_notebook_cells_field_is_found_by_its_own_name(self) -> None:
        dump = '<node content-desc="Code cell" bounds="[1,2][3,4]" />'

        self.assertEqual((1, 2, 3, 4), code_editor_bounds(dump))

    def test_a_dump_with_no_code_field_is_refused_with_the_name_it_looked_for(self) -> None:
        with self.assertRaises(ValueError) as refused:
            code_editor_bounds('<node content-desc="Terminal" bounds="[0,0][10,10]" />')
        self.assertIn("Code editor", str(refused.exception))


class FrameReadingTest(unittest.TestCase):
    def setUp(self) -> None:
        self.directory = tempfile.TemporaryDirectory()
        self.path = Path(self.directory.name) / "cell.png"

    def tearDown(self) -> None:
        self.directory.cleanup()

    def test_a_stroke_left_of_the_field_reads_as_a_drawn_frame(self) -> None:
        capture(self.path, stroke=True, number_bottom=50, code_bottom=50)

        reading = read(self.path, DUMP)

        self.assertTrue(reading.frame_drawn, reading)
        self.assertEqual([], reading.faults)

    def test_an_empty_strip_left_of_the_field_reads_as_a_frame_painted_over(self) -> None:
        capture(self.path, stroke=False, number_bottom=50, code_bottom=50)

        faults = read(self.path, DUMP).faults

        self.assertEqual(1, len(faults))
        self.assertIn("found only the cell's own background", faults[0])

    def test_a_number_ending_above_its_line_reads_as_a_baseline_fault(self) -> None:
        capture(self.path, stroke=True, number_bottom=38, code_bottom=50)

        faults = read(self.path, DUMP).faults

        self.assertEqual(1, len(faults))
        self.assertIn("share a baseline", faults[0])
        self.assertIn("row 38", faults[0])
        self.assertIn("row 50", faults[0])

    def test_antialiasing_within_the_slack_is_not_a_fault(self) -> None:
        capture(self.path, stroke=True, number_bottom=50 - BASELINE_SLACK_PX, code_bottom=50)

        self.assertEqual([], read(self.path, DUMP).faults)

    def test_the_readings_print_and_the_command_fails_only_on_a_fault(self) -> None:
        capture(self.path, stroke=True, number_bottom=50, code_bottom=50)
        self.assertEqual(0, main([str(self.path), self._dump()]))

        capture(self.path, stroke=False, number_bottom=38, code_bottom=50)
        self.assertEqual(1, main([str(self.path), self._dump()]))

    def test_every_line_of_a_cell_is_read_and_they_all_agree(self) -> None:
        multi_line_capture(self.path, code_bottoms=[30, 50, 70])

        reading = read(self.path, DUMP)

        self.assertEqual(3, len(reading.lines), reading)
        self.assertEqual([], reading.faults)

    def test_a_number_off_its_line_in_a_cell_of_several_is_the_line_reported(self) -> None:
        multi_line_capture(self.path, code_bottoms=[30, 50, 70], number_offset=-9)

        faults = read(self.path, DUMP).faults

        self.assertEqual(1, len(faults), faults)
        self.assertIn("share a baseline", faults[0])

    def test_a_capture_with_one_band_of_ink_is_refused_rather_than_called_aligned(self) -> None:
        capture(self.path, stroke=True, number_bottom=50, code_bottom=50)
        Image.new("RGB", (200, 90), CELL).save(self.path)

        with self.assertRaises(ValueError) as refused:
            read(self.path, DUMP)
        self.assertIn("expected a band of ink", str(refused.exception))

    def _dump(self) -> str:
        path = Path(self.directory.name) / "window.xml"
        path.write_text(DUMP, encoding="utf-8")
        return str(path)


class FaultsTest(unittest.TestCase):
    def test_both_faults_are_named_at_once(self) -> None:
        reading = FrameReading(
            field=(40, 10, 180, 70),
            cell_colour=CELL,
            frame_drawn=False,
            number_band=(44, 49),
            code_band=(80, 160),
            number_bottom=38,
            code_bottom=50,
        )

        self.assertEqual(2, len(reading.faults))


if __name__ == "__main__":
    unittest.main()
