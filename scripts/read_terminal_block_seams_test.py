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
    cell_seam_px,
    crossing_runs,
    ink_mask,
    measure,
    pitch_px,
    row_seam_px,
    runs_at,
    stroke_seam_px,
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


def paint(rects: list[tuple[int, int, int, int]]) -> Image.Image:
    """A frame with each `(left, top, width, height)` filled with ink on the terminal background."""
    image = Image.new("RGB", (200, 120), DARK)
    pixels = image.load()
    for left, top, width, height in rects:
        for x in range(left, left + width):
            for y in range(top, top + height):
                pixels[x, y] = INK
    return image


def mask_of(image: Image.Image) -> Image.Image:
    return ink_mask(image.convert("RGB"))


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

    def test_aWideJoinedRunIsNotACrossingWhenThePitchIsRounded(self) -> None:
        # Six joined cells of a 14.166 px grid read as 85 px against a whole-pixel pitch of 14;
        # the half-pixel pitch reading rounds once per cell, not once per run.
        runs = [(10, 85, 40), (100, 85, 40)]
        rows = rows_of(runs)
        self.assertEqual(crossing_runs(rows, 14.0), 0)

    def test_aGapBetweenStackedBlockRowsIsRead(self) -> None:
        # Two rows of block ink, two scanlines apart at the same columns: the seam the report shows.
        mask = mask_of(paint([(20, 26, 40, 12), (20, 40, 40, 12)]))
        self.assertEqual(row_seam_px(mask, AREA, 15.0), 2)

    def test_rowsWhoseInkTouchesHaveNoSeam(self) -> None:
        # The second row starts on the scanline the first ends on: one band, nothing between them.
        mask = mask_of(paint([(20, 26, 40, 14), (20, 40, 40, 12)]))
        self.assertEqual(row_seam_px(mask, AREA, 15.0), 0)

    def test_aBlankLineBetweenBandsIsNotASeam(self) -> None:
        # Twelve blank scanlines is a text row's own blank line, not a cell's seam.
        mask = mask_of(paint([(20, 26, 40, 12), (20, 50, 40, 12)]))
        self.assertEqual(row_seam_px(mask, AREA, 15.0), 0)

    def test_aSeamIsReadOnlyWhereTheTwoRowsShareColumns(self) -> None:
        # The band above is ink at other columns: a block row's neighbour is what it can join.
        mask = mask_of(paint([(120, 26, 40, 12), (20, 40, 40, 12)]))
        self.assertEqual(row_seam_px(mask, AREA, 15.0), 0)

    def test_aTextLineBelowBlockArtIsNotASeam(self) -> None:
        # An ordinary text line under the wordmark leaves the font's leading inset, not a block
        # row's seam: its stems are too narrow and its horizontal bars too short to be a block cell.
        block = [(20, 20, 40, 12)]
        text_line = [(30, 34, 2, 10), (40, 34, 10, 3), (60, 34, 2, 10), (74, 34, 8, 3)]
        mask = mask_of(paint(block + text_line))
        self.assertEqual(row_seam_px(mask, AREA, 15.0), 0)

    def test_aGapBetweenAdjacentBlocksIsRead(self) -> None:
        # Fourteen-pixel blocks starting every fifteenth column: a one-pixel seam between each pair.
        rows = rows_of([(10 + 15 * index, 14, 40) for index in range(5)])
        self.assertEqual(cell_seam_px(rows, 15.0), 1)

    def test_joinedCellsHaveNoSeam(self) -> None:
        # Blocks that fill their fifteen-pixel cells touch: one run, nothing between.
        rows = rows_of([(10 + 15 * index, 15, 40) for index in range(5)])
        self.assertEqual(cell_seam_px(rows, 15.0), 0)

    def test_aBlankCellBetweenTwoLettersIsNotASeam(self) -> None:
        # The gap a letter's own blank cell makes is a cell wide, not a seam.
        rows = rows_of([(10, 13, 40), (40, 13, 40)])
        self.assertEqual(cell_seam_px(rows, 15.0), 0)

    def test_aGapBetweenTwoRowsOfAThinStrokeIsRead(self) -> None:
        # A four-pixel vertical stroke across two rows, two scanlines apart: the seam a font's line
        # box leaves between two rows of a box-drawing edge.
        mask = mask_of(paint([(20, 20, 4, 12), (20, 34, 4, 12)]))
        self.assertEqual(stroke_seam_px(mask, AREA, 15.0), 2)

    def test_aThinStrokeThatRunsThroughHasNoSeam(self) -> None:
        # The same stroke with its second row starting where the first ends: one run, no seam.
        mask = mask_of(paint([(20, 20, 4, 14), (20, 34, 4, 12)]))
        self.assertEqual(stroke_seam_px(mask, AREA, 15.0), 0)

    def test_aStrokeWiderThanHalfACellIsNotAHairline(self) -> None:
        # A block's ink is the cell: a two-scanline gap in it is the glyph's own pattern, not a seam.
        mask = mask_of(paint([(20, 20, 12, 12), (20, 34, 12, 12)]))
        self.assertEqual(stroke_seam_px(mask, AREA, 15.0), 0)

    def test_aBlankLineInsideAStrokeIsNotASeam(self) -> None:
        # Twelve blank scanlines is a blank line of text between two strokes, not a cell's seam.
        mask = mask_of(paint([(20, 20, 4, 12), (20, 44, 4, 12)]))
        self.assertEqual(stroke_seam_px(mask, AREA, 15.0), 0)

    def test_theTallestThinStrokeIsTheOneRead(self) -> None:
        # A short stroke's seam does not stand in for the box edge's: the tallest hairline is read.
        mask = mask_of(paint([(20, 20, 4, 4), (20, 30, 4, 4), (60, 20, 4, 20), (60, 44, 4, 20)]))
        self.assertEqual(stroke_seam_px(mask, AREA, 15.0), 4)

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
        self.assertEqual(report["row_seam_px"], 0.0)
        self.assertEqual(report["cell_seam_px"], 2.0)  # 16-pixel ink on an 18-pixel step
        self.assertEqual(report["stroke_seam_px"], 0.0)

    def test_aJoinedBlockRunIsMeasuredWithoutAStepBetweenItsCells(self) -> None:
        # A seam-free wordmark: the top bar is one 4-cell run while the stems row below has more,
        # narrower runs. Picking by run count would read the stems row and crash on an empty step.
        with tempfile.TemporaryDirectory() as directory:
            calibration = pathlib.Path(directory) / "pitch.png"
            frame = pathlib.Path(directory) / "splash.png"
            draw([(10 + 15 * index, 6, 10) for index in range(6)]).save(calibration)
            paint(
                [
                    (10, 40, 60, 20),
                    (85, 40, 60, 20),
                    (10, 60, 14, 20),
                    (55, 60, 14, 20),
                    (85, 60, 14, 20),
                    (130, 60, 14, 20),
                    (10, 80, 60, 20),
                    (85, 80, 60, 20),
                ]
            ).save(frame)
            report = measure(frame, calibration, area=AREA)
        self.assertEqual(report["pitch_px"], 15.0)
        self.assertEqual(report["block_step_px"], 15.0)
        self.assertEqual(report["row_seam_px"], 0.0)
        self.assertEqual(report["cell_seam_px"], 0.0)
        self.assertEqual(report["stroke_seam_px"], 0.0)

    def test_aSeamInsideABandWithMoreStemRunsIsStillRead(self) -> None:
        # A one-pixel seam splits the top bar into two runs; the stems row still has more runs, so
        # the band's ink is what must choose the top bar for the seam to be read.
        with tempfile.TemporaryDirectory() as directory:
            calibration = pathlib.Path(directory) / "pitch.png"
            frame = pathlib.Path(directory) / "splash.png"
            draw([(10 + 15 * index, 6, 10) for index in range(6)]).save(calibration)
            paint(
                [
                    (10, 40, 29, 20),
                    (40, 40, 30, 20),
                    (10, 60, 14, 20),
                    (55, 60, 14, 20),
                    (85, 60, 14, 20),
                    (130, 60, 14, 20),
                ]
            ).save(frame)
            report = measure(frame, calibration, area=AREA)
        self.assertEqual(report["cell_seam_px"], 1.0)


if __name__ == "__main__":
    unittest.main()
