#!/usr/bin/env python3
"""How far a splash frame's block and box glyphs stray from the cells they were measured for.

The terminal's rule is that a run whose font advance disagrees with its `wcwidth` is scaled into
the columns it occupies (`TerminalCanvas.drawIntoColumns`, ADR-0219), and what a person sees is its
effect on a frame: adjacent block cells step at the *cell pitch* rather than at the fallback font's
0.708 em, and a block's ink stays inside its own cell. This reads those facts off a PNG, because
the terminal draws to a `Canvas` and neither Maestro nor a UI dump can read its pixels
(`docs/architecture/cross-cutting.md` §8.6).

**And the seams an ink glyph leaves.** A seam is a gap narrower than half a cell: between two
adjacent block cells of one row (`cell_seam_px`), between the block band and a stacked neighbour it
shares columns with (`row_seam_px`), and inside one thin vertical stroke across the rows it spans
(`stroke_seam_px`). A gap of a cell or more is a blank the row's own text put there, and reads as 0 -
no drawing rule closes one.

**The pitch comes from a calibration frame, not from a number here.** A row of identical glyphs -
what the demo types before it starts opencode - puts one glyph in each cell, so the step between
their ink is the pitch itself, measured on the same device, font and font scale as the splash.

**The dump gives the area, not the rows.** A terminal row's text is *not* in a `uiautomator dump` on
`SM-X216B`: the tree holds the input field spanning the canvas and no per-row `Text` nodes, so the
footer's own text is pinned by `OpencodeSplashReplayTest` instead - the JVM replay of the recorded
stream, which asserts the grid holds all thirteen glyphs of `ctrl+p commands`. What this reads from
the dump is where the terminal is, so the app's own chrome cannot be mistaken for ink.

A measurement, not a gate: it prints what it found and exits 0.

    python3 scripts/read_terminal_block_seams.py --frame 01-splash.png --dump 01-splash.xml \
        --calibration 00-pitch.png
    pitch_px=14.5 block_step_px=14.5 crossing_runs=0 row_seam_px=2 cell_seam_px=1 stroke_seam_px=4

Tests in read_terminal_block_seams_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import pathlib
import statistics
import sys
import xml.etree.ElementTree as ElementTree

from PIL import Image

#: The node whose bounds are the terminal's canvas - `TerminalInputField`'s own name, the field
#: `TerminalPaneBody` stretches over the canvas.
TERMINAL_INPUT = "Terminal input"
#: A pixel is ink when its luminance is at least this. The terminal's background is #0d0d0d (13) and
#: a glyph is #d0d0d0 (208), while the antialiased seam between two block cells is #262626-#444444
#: (38-68) in the report's own captures - the seam must split two cells, not join them.
INK_LUMINANCE = 100
#: A step wider than this share of the pitch is a gap the row's text put there, not a cell.
GAP_SHARE = 1.6
#: Run starts are whole pixels, so a 14.81 px pitch reads as 14 or 15; readings closer than this
#: are the same number.
PIXEL = 0.5

Bounds = tuple[int, int, int, int]
Run = tuple[int, int]


@dataclasses.dataclass(frozen=True)
class Band:
    """One row of text: the first and last scanline carrying ink, blank lines between bands."""

    top: int
    bottom: int


def terminal_area(dump: str | pathlib.Path) -> Bounds:
    """The terminal canvas's `(left, top, right, bottom)` from the dump's input field.

    ```
    area = terminal_area("01-splash.xml")  # (774, 192, 1920, 984)
    ```
    """
    for node in ElementTree.parse(dump).getroot().iter("node"):
        if node.get("content-desc") == TERMINAL_INPUT:
            return _parse_bounds(node.get("bounds") or "")
    raise ValueError(f"{dump} holds no node named {TERMINAL_INPUT!r}; expected a uiautomator dump of a terminal")


def _parse_bounds(text: str) -> Bounds:
    left, rest = text.lstrip("[").split(",", 1)
    top, rest = rest.split("]", 1)
    right, bottom = rest.lstrip("[").split(",", 1)
    return int(left), int(top), int(right), int(bottom.rstrip("]"))


def ink_mask(image: Image.Image) -> Image.Image:
    """The frame as ink and background: white where a pixel is at or above [INK_LUMINANCE]."""
    return image.convert("L").point(lambda value: 255 if value >= INK_LUMINANCE else 0)


def text_bands(mask: Image.Image, area: Bounds) -> list[Band]:
    """Every horizontal band of [area] that carries ink, top to bottom."""
    left, top, right, bottom = area
    cropped = mask.crop(area)
    bands: list[Band] = []
    start: int | None = None
    for row in range(bottom - top):
        inked = cropped.crop((0, row, right - left, row + 1)).getbbox() is not None
        if inked and start is None:
            start = row
        elif not inked and start is not None:
            bands.append(Band(top + start, top + row - 1))
            start = None
    if start is not None:
        bands.append(Band(top + start, bottom - 1))
    return bands


def runs_at(mask: Image.Image, y: int, x_range: tuple[int, int]) -> tuple[Run, ...]:
    """The bright runs on scanline [y] inside [x_range], left to right, ends inclusive."""
    x0, x1 = x_range
    row = mask.crop((x0, y, x1, y + 1)).tobytes()
    runs: list[list[int]] = []
    for offset, value in enumerate(row):
        if not value:
            continue
        if runs and runs[-1][1] == x0 + offset - 1:
            runs[-1][1] = x0 + offset
        else:
            runs.append([x0 + offset, x0 + offset])
    return tuple((start, end) for start, end in runs)


def _densest_row(mask: Image.Image, band: Band, x_range: tuple[int, int]) -> tuple[Run, ...]:
    # Total ink, not the number of runs: a seam-free frame joins adjacent blocks into one run, so
    # counting runs would pick the stems row beneath the joined top bar and leave no block step.
    return max(
        (runs_at(mask, y, x_range) for y in range(band.top, band.bottom + 1)),
        key=lambda runs: sum(_width(run) for run in runs),
        default=(),
    )


def _rows(mask: Image.Image, area: Bounds) -> list[tuple[Run, ...]]:
    return [_densest_row(mask, band, (area[0], area[2])) for band in text_bands(mask, area)]


def pitch_px(rows: list[tuple[Run, ...]]) -> float:
    """The cell pitch, read off a row of identical glyphs: the band with the most even steps.

    A calibration row puts one glyph in each cell, so its steps are all the pitch. The row whose
    modal step covers the most of its own steps is taken, which no row of mixed text can match.
    """
    best = (0, 0.0)
    for row in rows:
        steps = _steps(row, pitch=0.0)
        if not steps:
            continue
        mode = statistics.mode(steps)
        even = sum(1 for step in steps if abs(step - mode) <= 1)
        if even > best[0]:
            best = (even, float(statistics.median([step for step in steps if abs(step - mode) <= 1])))
    if not best[0]:
        raise ValueError("no row of evenly spaced runs; expected a calibration row of identical glyphs")
    return best[1]


def block_band(rows: list[tuple[Run, ...]]) -> tuple[Run, ...]:
    """The band holding the widest run: the block art, where a cell's ink is widest on the screen."""
    if not rows:
        raise ValueError("no text bands in the terminal area; expected a screen with ink on it")
    return max(rows, key=lambda row: max((_width(run) for run in row), default=0))


def block_step_px(rows: list[tuple[Run, ...]], pitch: float) -> float:
    """The step between adjacent block cells, read on the band whose runs are widest.

    Adjacent block cells that meet on the pixel grid merge into one run, so a seam-free band has
    no pair of runs to step between; there the run's width over the cells it covers is the step.

    ```
    block_step_px(rows, 15.0)  # 18.0 when the blocks step at 18; 15.0 when four joined cells span 60
    ```
    """
    band = block_band(rows)
    steps = _steps(band, pitch)
    if steps:
        return float(statistics.median(steps))
    joined = [_width(run) / max(1, round(_width(run) / pitch)) for run in band if _width(run) > pitch * GAP_SHARE]
    if not joined:
        raise ValueError("no block run wider than a cell to measure a step from; expected joined block cells")
    return float(statistics.median(joined))


def crossing_runs(rows: list[tuple[Run, ...]], pitch: float) -> int:
    """Runs on the block band whose ink is wider than the cells it occupies.

    A run spanning two adjacent cells is exactly two cells' ink (the seam inside it closed), so the
    cells are what the run's own width rounds to: only ink that overshoots *its* cells has left them.
    The pitch is read on whole pixels, so its half-pixel rounding scales with the cells a run spans.
    """

    def overshoots(run: Run) -> bool:
        cells = max(1, round(_width(run) / pitch))
        return _width(run) > cells * pitch + cells * PIXEL

    return sum(1 for run in block_band(rows) if overshoots(run))


def cell_seam_px(rows: list[tuple[Run, ...]], pitch: float) -> int:
    """The narrowest gap between two adjacent block cells, or 0 when their inks touch.

    A seam is narrower than half a cell; anything wider is a blank cell the row's own text put there,
    which no drawing rule can close. Read on the block band, where two blocks sit side by side.
    """
    band = block_band(rows)
    gaps = [following[0] - current[1] - 1 for current, following in zip(band, band[1:], strict=False)]
    return min((gap for gap in gaps if 0 < gap < pitch / 2), default=0)


def row_seam_px(mask: Image.Image, area: Bounds, pitch: float) -> int:
    """The narrowest gap between the block band and a stacked neighbour it shares columns with.

    The neighbour is the band directly above or below, and the gap is the blank scanlines between
    them - a seam when it is narrower than half a cell, a blank line of text when it is wider. A
    neighbour that inks other columns cannot be joined to, so it is no seam; neither can an
    ordinary text line, whose glyph runs are thinner than a block cell, even when the font's
    leading leaves it closer than half a cell to the block above.
    """
    bands = text_bands(mask, area)
    if len(bands) < 2:
        return 0
    rows = [_densest_row(mask, band, (area[0], area[2])) for band in bands]
    block = _block_band_index(rows)
    extents = _x_extents(mask, bands[block], area)
    gaps = _stacked_gaps(mask, area, bands, block, extents, pitch)
    return min((gap for gap in gaps if gap < pitch / 2), default=0)


def stroke_seam_px(mask: Image.Image, area: Bounds, pitch: float) -> int:
    """The narrowest blank-scanline gap inside the frame's tallest thin vertical stroke, or 0.

    A box-drawing edge is a hairline - its ink on any scanline is narrower than half a cell, where a
    block's is the whole cell - so the column carrying the most such scanlines is the frame's tallest
    stroke, opencode's prompt-box edge. The blank scanlines inside its extent are what a font's line
    box leaves between two rows; a gap of a cell or more is a blank line the program itself drew, and
    reads as 0, since no drawing rule closes one.

    ```
    stroke_seam_px(mask, area, pitch)   # 4 while the font draws ┃, 0 once the terminal inks it
    ```
    """
    columns = _thin_stroke_scanlines(mask, area, pitch)
    if not columns:
        return 0
    tallest = max(columns, key=lambda column: len(columns[column]))
    return min((gap for gap in _gaps(columns[tallest]) if gap < pitch / 2), default=0)


def _thin_stroke_scanlines(mask: Image.Image, area: Bounds, pitch: float) -> dict[int, list[int]]:
    """Every column a hairline inks, with the scanlines it carries - the widest stroke included."""
    left, top, right, bottom = area
    columns: dict[int, list[int]] = {}
    for y in range(top, bottom):
        for start, end in runs_at(mask, y, (left, right)):
            if end - start + 1 >= pitch / 2:
                continue
            for x in range(start, end + 1):
                columns.setdefault(x, []).append(y)
    return columns


def _gaps(scanlines: list[int]) -> list[int]:
    """The blank scanlines between one column's ink runs, in order."""
    gaps = [following - current - 1 for current, following in zip(scanlines, scanlines[1:], strict=False)]
    return [gap for gap in gaps if gap > 0]


def _block_band_index(rows: list[tuple[Run, ...]]) -> int:
    return max(range(len(rows)), key=lambda index: max((_width(run) for run in rows[index]), default=0))


def _stacked_gaps(
    mask: Image.Image,
    area: Bounds,
    bands: list[Band],
    block: int,
    extents: list[Run],
    pitch: float,
) -> list[int]:
    gaps: list[int] = []
    for neighbour in (block - 1, block + 1):
        if not 0 <= neighbour < len(bands):
            continue
        if not _has_block_ink(mask, bands[neighbour], area, pitch):
            continue
        if not _overlaps(extents, _x_extents(mask, bands[neighbour], area)):
            continue
        upper, lower = sorted((bands[block], bands[neighbour]), key=lambda band: band.top)
        gap = lower.top - upper.bottom - 1
        if gap > 0:
            gaps.append(gap)
    return gaps


def _has_block_ink(mask: Image.Image, band: Band, area: Bounds, pitch: float) -> bool:
    """Whether [band] carries a block-sized rectangle, not a text stroke.

    A block cell inks at least half a cell wide and tall; a glyph's stem is tall and thin, and its
    horizontal bar wide and thin, so neither is mistaken for the stacked block row of a seam.
    """
    minimum = pitch / 2 - PIXEL
    streak: dict[int, int] = {}
    for y in range(band.top, band.bottom + 1):
        wide: set[int] = set()
        for start, end in runs_at(mask, y, (area[0], area[2])):
            if _width((start, end)) >= minimum:
                wide.update(range(start, end + 1))
        for column in list(streak):
            if column not in wide:
                del streak[column]
        for column in wide:
            streak[column] = streak.get(column, 0) + 1
            if streak[column] >= minimum:
                return True
    return False


def _x_extents(mask: Image.Image, band: Band, area: Bounds) -> list[Run]:
    """Every column [band] inks, as merged intervals - what it can join a neighbour along."""
    runs = sorted(run for y in range(band.top, band.bottom + 1) for run in runs_at(mask, y, (area[0], area[2])))
    merged: list[list[int]] = []
    for start, end in runs:
        if merged and start <= merged[-1][1] + 1:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return [(start, end) for start, end in merged]


def _overlaps(left: list[Run], right: list[Run]) -> bool:
    return any(left_run[0] <= right_run[1] and right_run[0] <= left_run[1] for left_run in left for right_run in right)


def _steps(row: tuple[Run, ...], pitch: float) -> list[int]:
    return [
        following[0] - current[0]
        for current, following in zip(row, row[1:], strict=False)
        if pitch == 0.0 or following[0] - current[0] <= pitch * GAP_SHARE
    ]


def _width(run: Run) -> int:
    return run[1] - run[0] + 1


def measure(
    frame: str | pathlib.Path,
    calibration: str | pathlib.Path,
    dump: str | pathlib.Path | None = None,
    calibration_dump: str | pathlib.Path | None = None,
    area: Bounds | None = None,
) -> dict[str, float]:
    """The pitch, the block step and the crossing runs of one splash frame.

    ```
    report = measure("01-splash.png", "00-pitch.png", "01-splash.xml")  # {'pitch_px': 14.5, ...}
    ```
    """
    if area is None:
        if dump is None:
            raise ValueError("a frame needs either a dump with the terminal's bounds or an explicit area")
        area = terminal_area(dump)
    calibration_area = terminal_area(calibration_dump) if calibration_dump else area
    pitch = pitch_px(_rows(ink_mask(Image.open(calibration).convert("RGB")), calibration_area))
    mask = ink_mask(Image.open(frame).convert("RGB"))
    rows = _rows(mask, area)
    return {
        "pitch_px": pitch,
        "block_step_px": block_step_px(rows, pitch),
        "crossing_runs": float(crossing_runs(rows, pitch)),  # read on the block band alone
        "row_seam_px": float(row_seam_px(mask, area, pitch)),
        "cell_seam_px": float(cell_seam_px(rows, pitch)),
        "stroke_seam_px": float(stroke_seam_px(mask, area, pitch)),
    }


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--frame", required=True, type=pathlib.Path)
    parser.add_argument("--calibration", required=True, type=pathlib.Path)
    parser.add_argument("--dump", type=pathlib.Path)
    parser.add_argument("--calibration-dump", type=pathlib.Path)
    parser.add_argument("--area", help="left,top,right,bottom; the dump's terminal bounds if omitted")
    arguments = parser.parse_args(argv)
    area: Bounds | None = None
    if arguments.area:
        parts = [int(value) for value in arguments.area.split(",")]
        if len(parts) != 4:
            raise ValueError(f"--area is {arguments.area!r}; expected left,top,right,bottom")
        area = (parts[0], parts[1], parts[2], parts[3])
    report = measure(
        arguments.frame,
        arguments.calibration,
        arguments.dump,
        arguments.calibration_dump,
        area,
    )
    for name, value in report.items():
        print(f"{name}={value:g}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv[1:]))
