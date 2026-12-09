#!/usr/bin/env python3
"""Reads a code cell's frame and its line-number baselines off a capture and a dump of the same moment.

Two readings, both off the pixels a reader sees:

- **the frame is drawn at the cell's top-left** - a stroke, not the cell's own background, in the
  strip left of the code field and above its middle. With the gutter painted as a sibling outside
  the frame that strip is empty of anything but background, which is the fault a reader reports as
  "the corner and the left border are gone".
- **each number stands on its line** - the drawn number's ink ends on the same row as the code's
  on the line it numbers, within a couple of pixels of antialiasing, and this is read on *every*
  line of the cell rather than the first: a cell of four lines is four numbers to stand on four
  lines, and a reading of one line would pass a cell whose other three slipped.

The gutter is looked for on both sides of the field's own node, because the branch this was written
for draws it outside: with wrapping off the numbers are a sibling of the field, so the field's node
starts at the first character of the code and a reading that only looked inside the field compared
one column of code with another and could never see a number at all.

Both are read from the image rather than from the palette, so the reading holds in either theme:
a stroke is a colour the cell's own background is not, and ink is anything much lighter.

```
python3 scripts/read_cell_frame.py shot.png window.xml   # prints the readings, exits 1 on a fault
```

Tests in read_cell_frame_test.py.
"""

from __future__ import annotations

import re
import sys
from collections import Counter
from dataclasses import dataclass
from pathlib import Path
from typing import cast

from PIL import Image

#: One pixel, as Pillow hands it back for an `RGB` image.
type Colour = tuple[int, int, int]

#: The accessible names a code field carries: a notebook cell names it `CODE_CELL_NAME`
#: (`app/src/main/java/com/jupydroid/app/ui/editor/EditorCell.kt`) and a field drawn on its own
#: takes `CODE_EDITOR_NAME` (`app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`).
CODE_FIELD_NAMES = ("Code cell", "Code editor")

#: A colour this far from the cell's background is a drawn line, not an antialiased edge of it.
STROKE_DIFFERENCE = 12

#: What counts as ink: the code and its numbers are far lighter than any background.
INK_LUMINANCE = 0.30

#: Antialiasing moves an ink row by one or two; the fault moves it by the box's inner padding.
BASELINE_SLACK_PX = 2

#: Columns of emptiness that separate one drawing from the next. Narrower than a monospace space,
#: so a code line splits into its words - and the number, which is right-aligned at the gutter's
#: edge with only that space before the code, becomes a band of its own.
COLUMN_GAP_PX = 3

#: How far left of the field the frame's own stroke can sit - the box's padding and its border.
STROKE_REACH_PX = 48

BOUNDS = re.compile(
    r'content-desc="('
    + "|".join(re.escape(name) for name in CODE_FIELD_NAMES)
    + r')"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'
)


@dataclass(frozen=True)
class FrameReading:
    """What one capture and its dump say about one code cell."""

    field: tuple[int, int, int, int]
    cell_colour: Colour
    frame_drawn: bool
    number_band: tuple[int, int]
    code_band: tuple[int, int]
    number_bottom: int
    code_bottom: int
    #: One pair per line of the cell, top to bottom: where the number's ink ends and where the code's
    #: does. A line one of them does not reach - a blank line has a number and no code - is left out.
    lines: tuple[tuple[int, int], ...] = ()
    #: Where a line of code starts with no number beside it and no code above it: the whole of a line
    #: the gutter never numbered. A wrapped line's continuation is no such line - the number counts the
    #: logical line, so its second row has code and no number by design.
    unnumbered: tuple[int, ...] = ()
    #: Where a number's ink ends on a line that drew no code - a blank line of a cell, which its gutter
    #: still numbers.
    codeless: tuple[int, ...] = ()

    @property
    def worst_line(self) -> tuple[int, int]:
        """The pair a reader would point at: a line of code with no number, else the furthest apart."""
        if self.unnumbered:
            numbers = self.codeless or [number for number, _ in self.lines]
            return (numbers[0] if numbers else -1, self.unnumbered[0])
        pairs = self.lines or ((self.number_bottom, self.code_bottom),)
        return max(pairs, key=lambda pair: abs(pair[0] - pair[1]))

    @property
    def baselines_agree(self) -> bool:
        """Whether every line of code has a number whose ink ends on the row its code's does."""
        if not self.lines or self.unnumbered:
            return False
        return abs(self.worst_line[0] - self.worst_line[1]) <= BASELINE_SLACK_PX

    @property
    def faults(self) -> list[str]:
        """Every reading that does not hold, in the words a reader would use."""
        faults: list[str] = []
        if not self.frame_drawn:
            faults.append(
                f"expected a stroke left of the field at {self.field} and above its middle; "
                f"found only the cell's own background {self.cell_colour}",
            )
        if not self.baselines_agree:
            number, code = self.worst_line
            faults.append(
                f"expected every number and its line to share a baseline; one number's ink ends on "
                f"row {number} and its code's on row {code}, of {len(self.lines) or 1} line(s) read "
                f"(bands {self.number_band} and {self.code_band})",
            )
        return faults


def code_editor_bounds(window_xml: str) -> tuple[int, int, int, int]:
    """The first code field's `left, top, right, bottom` in pixels, from a `uiautomator` dump."""
    found = BOUNDS.search(window_xml)
    if found is None:
        names = " or ".join(f'"{name}"' for name in CODE_FIELD_NAMES)
        raise ValueError(f"no node with content-desc={names} in the dump; expected one node per code field")
    _, left, top, right, bottom = found.groups()
    return int(left), int(top), int(right), int(bottom)


def _luminance(colour: Colour) -> float:
    red, green, blue = colour
    return (0.2126 * red + 0.7152 * green + 0.0722 * blue) / 255


def _differs(one: Colour, other: Colour, threshold: int) -> bool:
    return max(abs(a - b) for a, b in zip(one, other, strict=True)) > threshold


def _stroke_left_of_field(pixels: list[list[Colour]], field: tuple[int, int, int, int], cell: Colour) -> bool:
    left, top, _, bottom = field
    middle = (top + bottom) // 2
    for x in range(max(0, left - STROKE_REACH_PX), left):
        for y in range(top, middle):
            if _differs(pixels[y][x], cell, STROKE_DIFFERENCE):
                return True
    return False


def _gutter_columns(pixels: list[list[Colour]], field: tuple[int, int, int, int]) -> list[int]:
    """The columns left of the field that draw the gutter's digits, which a drawn frame does not.

    With wrapping off the numbers are a sibling of the field rather than part of it, so the field's
    node starts at the first character of the code and the numbers sit outside it - the shape the
    frame was reported painted over. A frame's stroke there spans the field's whole height; a digit
    spans one line of it, so a column inked on some rows but not most of them is a digit's.
    """
    left, top, right, bottom = field
    height = bottom - top
    if height <= 0:
        return []
    inked = [
        sum(1 for y in range(top, bottom) if _luminance(pixels[y][x]) > INK_LUMINANCE)
        for x in range(max(0, left - STROKE_REACH_PX), left)
    ]
    return [max(0, left - STROKE_REACH_PX) + at for at, count in enumerate(inked) if 0 < count < height // 2]


def _ink_bands(pixels: list[list[Colour]], field: tuple[int, int, int, int]) -> list[tuple[int, int]]:
    left, top, right, bottom = field
    inked = [any(_luminance(pixels[y][x]) > INK_LUMINANCE for y in range(top, bottom)) for x in range(left, right)]
    bands: list[tuple[int, int]] = []
    start = -1
    gap = 0
    for offset, has_ink in enumerate(inked):
        if has_ink and start < 0:
            start, gap = offset, 0
        elif has_ink:
            gap = 0
        elif start >= 0:
            gap += 1
            if gap > COLUMN_GAP_PX:
                bands.append((left + start, left + offset - gap + 1))
                start = -1
    if start >= 0:
        bands.append((left + start, right))
    return bands


def _baseline(pixels: list[list[Colour]], band: tuple[int, int], rows: tuple[int, int]) -> int:
    """The row most of [band]'s glyphs rest on between [rows], or -1 where the band has no ink.

    The baseline rather than the last row of ink: a descender - the `p` of `import`, the `y` of `sys` -
    reaches below every glyph that rests on the line, so the last row of ink is the descender's and
    two lines of different words would never agree. Most columns of a line end on its baseline, so the
    modal bottom is the line's own and a descender is a minority of columns.
    """
    start, end = band
    top, bottom = rows
    bottoms = []
    for x in range(start, end):
        found = -1
        for y in range(top, bottom):
            if _luminance(pixels[y][x]) > INK_LUMINANCE:
                found = y
        if found >= 0:
            bottoms.append(found)
    if not bottoms:
        return -1
    counts = Counter(bottoms)
    most = max(counts.values())
    return min(row for row, count in counts.items() if count == most)


def _lowest(pixels: list[list[Colour]], band: tuple[int, int], rows: tuple[int, int]) -> int:
    """The lowest row of ink in [band] between [rows], or -1 where the band has none.

    A digit rests on the baseline and has nothing below it, so its lowest ink *is* the row its line's
    code rests on - where a run of code's lowest ink is a descender's and needs the modal bottom.
    """
    start, end = band
    top, bottom = rows
    found = -1
    for y in range(top, bottom):
        if any(_luminance(pixels[y][x]) > INK_LUMINANCE for x in range(start, end)):
            found = y
    return found


def _row_bands(pixels: list[list[Colour]], field: tuple[int, int, int, int]) -> list[tuple[int, int]]:
    """One row range per text line of the field, top to bottom - what every line of the cell draws in.

    A line is read off the rows rather than off one column because the cell has one: a mark above a
    glyph (an "i"'s dot, a digit's flag) is a run of its own in a column, so a column's first run is
    not the line's, and a cell of four lines is four rows a column reading would run together.
    """
    left, top, right, bottom = field
    inked = [any(_luminance(pixels[y][x]) > INK_LUMINANCE for x in range(left, right)) for y in range(top, bottom)]
    bands: list[tuple[int, int]] = []
    start = -1
    for offset, has_ink in enumerate(inked):
        if has_ink and start < 0:
            start = offset
        elif not has_ink and start >= 0:
            bands.append((top + start, top + offset))
            start = -1
    if start >= 0:
        bands.append((top + start, bottom))
    return bands


def _pixels(image: Image.Image) -> list[list[Colour]]:
    """Every pixel of the capture, row by row, in the one shape the readings below index."""
    return [[cast(Colour, image.getpixel((x, y))) for x in range(image.width)] for y in range(image.height)]


def read(image_path: Path, window_xml: str) -> FrameReading:
    """One code cell's frame and baseline readings from a capture and the dump of the same moment."""
    image = Image.open(image_path).convert("RGB")
    pixels = _pixels(image)
    field = code_editor_bounds(window_xml)
    left, top, right, bottom = field
    cell = pixels[(top + bottom) // 2][left + 2]
    bands = _ink_bands(pixels, field)
    if not bands:
        raise ValueError(
            f"expected a band of ink for the code, got none in {field}: nothing was drawn in the field",
        )
    outside = _gutter_columns(pixels, field)
    if outside:
        number_band = (min(outside), max(outside) + 1)
        code_band = max(bands, key=lambda band: band[1] - band[0])
    else:
        if len(bands) < 2:
            raise ValueError(
                f"expected a band of ink for the numbers and one for the code, got {bands} in {field}: "
                "a capture whose number touches its code cannot be read",
            )
        number_band = bands[0]
        code_band = max(bands[1:], key=lambda band: band[1] - band[0])
    per_line = [
        (_lowest(pixels, number_band, rows), _baseline(pixels, code_band, rows)) for rows in _row_bands(pixels, field)
    ]
    lines = tuple((number, code) for number, code in per_line if number >= 0 and code >= 0)
    unnumbered = tuple(
        code
        for at, (number, code) in enumerate(per_line)
        if number < 0 <= code and not (at > 0 and per_line[at - 1][1] >= 0)
    )
    codeless = tuple(number for number, code in per_line if code < 0 <= number)
    first_number, first_code = lines[0] if lines else (-1, -1)
    return FrameReading(
        field=field,
        cell_colour=cell,
        frame_drawn=_stroke_left_of_field(pixels, field, cell),
        number_band=number_band,
        code_band=code_band,
        number_bottom=first_number,
        code_bottom=first_code,
        lines=lines,
        unnumbered=unnumbered,
        codeless=codeless,
    )


def main(arguments: list[str]) -> int:
    """Print the readings and exit 1 naming every one that does not hold."""
    if len(arguments) != 2:
        print("usage: read_cell_frame.py <capture.png> <window.xml>", file=sys.stderr)
        return 2
    reading = read(Path(arguments[0]), Path(arguments[1]).read_text(encoding="utf-8"))
    print(f"field bounds: {reading.field}, cell background: {reading.cell_colour}")
    print(f"frame drawn left of the field: {reading.frame_drawn}")
    print(f"number band {reading.number_band}, code band {reading.code_band}")
    for at, (number, code) in enumerate(reading.lines, start=1):
        print(f"line {at}: the number's ink ends on row {number}, its code's on row {code}")
    faults = reading.faults
    for fault in faults:
        print(f"FAIL: {fault}", file=sys.stderr)
    return 1 if faults else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
