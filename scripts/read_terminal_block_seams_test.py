#!/usr/bin/env python3
"""Tests for read_terminal_block_seams.py.

The frames are drawn here rather than checked in: what the module reads is a pixel pattern, and a
small drawn frame states that pattern exactly (a pitch, a run's width) where a real capture only
exhibits it. The real frames it was measured against are in the tablet run's local evidence.
"""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from PIL import Image
from read_terminal_block_seams import (
    block_step_px,
    crossing_runs,
    ink_mask,
    measure,
    pitch_px,
    runs_at,
    terminal_area,
    text_bands,
)

DARK = (13, 13, 13)
INK = (208, 208, 208)
AREA = (0, 0, 200, 120)


def draw(runs: list[tuple[int, int, int]], height: int = 14, size: tuple[int, int] = (200, 120)) -> Image.Image:
    """A frame with [runs] as `(start, width, y)` bright rectangles on the terminal background."""
    image = Image.new("RGB", size, DARK)
    pixels = image.load()
    for start, width, run_y in runs:
        for x in range(start, start + width):
            for row in range(run_y, min(run_y + height, size[1])):
                pixels[x, row] = INK
    return image


def rows_of(runs: list[tuple[int, int, int]]) -> list[tuple[tuple[int, int], ...]]:
    """The runs of a one-band frame, as the module reads them."""
    with tempfile.TemporaryDirectory() as directory:
        path = pathlib.Path(directory) / "text.png"
        draw(runs).save(path)
        mask = ink_mask(Image.open(path).convert("RGB"))
        bands = text_bands(mask, AREA)
        return [runs_at(mask, band.top, (0, AREA[2])) for band in bands]


class SeamReadsTest(unittest.TestCase):
    def test_theStepBetweenIdenticalGlyphsIsThePitch(self) -> None:
        # A calibration row: six-pixel glyphs, one per cell, starting every fifteenth column.
        runs = [(10 + 15 * index, 6, 10) for index in range(6)]
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "pitch.png"
            draw(runs).save(path)
            mask = ink_mask(Image.open(path).convert("RGB"))
            band = text_bands(mask, AREA)[0]
            self.assertEqual(pitch_px([runs_at(mask, band.top, (0, AREA[2]))]), 15.0)

    def test_aBlockDrawnAtTheFallbackAdvanceIsWiderThanItsCell(self) -> None:
        # The fallback's 16-pixel block in a 15-pixel cell, stepping 18: the drift and the overrun.
        runs = [(10 + 18 * index, 16, 40) for index in range(5)]
        rows = rows_of(runs)
        self.assertEqual(block_step_px(rows, 15.0), 18.0)
        self.assertEqual(crossing_runs(rows, 15.0), 5)

    def test_aScaledBlockStaysInsideItsCell(self) -> None:
        # The same block drawn into its 15-pixel cell: 13 pixels wide, starting every fifteenth column.
        runs = [(10 + 15 * index, 13, 40) for index in range(5)]
        rows = rows_of(runs)
        self.assertEqual(block_step_px(rows, 15.0), 15.0)
        self.assertEqual(crossing_runs(rows, 15.0), 0)

    def test_twoJoinedCellsAreNotACrossing(self) -> None:
        # Adjacent cells whose inks touch are one run of two cells, not ink outside its own cell.
        runs = [(10, 28, 40), (40, 28, 40)]
        rows = rows_of(runs)
        self.assertEqual(crossing_runs(rows, 15.0), 0)

    def test_theTerminalAreaIsReadFromTheInputFieldsBounds(self) -> None:
        dump = pathlib.Path(__file__).parent / "testdata" / "terminal-block-seams" / "one-dump.xml"
        self.assertEqual(terminal_area(dump), (774, 192, 1920, 984))

    def test_theMeasurementReadsThePitchFromTheCalibrationAndTheStepFromTheFrame(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            calibration = pathlib.Path(directory) / "pitch.png"
            frame = pathlib.Path(directory) / "splash.png"
            draw([(10 + 15 * index, 6, 10) for index in range(6)]).save(calibration)
            draw([(10 + 18 * index, 16, 40) for index in range(5)]).save(frame)
            report = measure(frame, calibration, area=AREA)
        self.assertEqual(report["pitch_px"], 15.0)
        self.assertEqual(report["block_step_px"], 18.0)
        self.assertEqual(report["crossing_runs"], 5.0)


if __name__ == "__main__":
    unittest.main()
