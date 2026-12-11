# ADR-0229 — A box-drawing stroke is laid out on whole pixels

Status: accepted
Date: 2026-12-11

## Context

[ADR-0228](0228-a-glyph-that-must-join-its-neighbour-is-drawn-into-its-cell.md) decided that a glyph
whose ink must join its neighbour is drawn by the terminal, in its own cell. The block elements are
shares of the cell, so a fraction of it is the shape. Box drawing is a line, and a line's job is to
meet the line in the next cell at the same scanline or column.

On `SM-X216B` a cell is **14.81 x 30.77 px**. A stroke laid out in fractions of that cell ends on a
fractional coordinate: two stacked cells' strokes meet at, say, y = 30.77, and each covers part of
the same scanline. Two partial coverages of the same pixel composite to roughly **0.82** of the ink,
so the join reads as a dim scanline across the very border it exists to draw - the same class of
defect ADR-0219 measured at the row boundary, moved to the join inside it.

The cell is also taller than it is wide (30.77 against 14.81). An eighth of the height is 3.85 px and
an eighth of the width 1.85 px, so a light `─` drawn as an eighth of the height would come out twice
as heavy as a light `│` drawn as an eighth of the width, and a box's top border would read heavier
than its sides.

## Decision drivers

- The join is the whole point: two cells' lines must name one edge, not two partial ones.
- One weight per glyph: `─` and `│` are one weight in every font.
- The block half already works in fractions and must not move; only the line geometry needs pixels.
- A cell's pixel size is measured per device and font size, so the layout is computed at draw time.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Fractions of the cell, as the blocks are | One model for the whole class | The join lands on a fractional scanline and composites dim; a height share doubles the horizontal weight |
| Whole pixels, rounded once per cell (chosen) | Two cells name one integer edge; a stroke is the pixels it measures as; one thickness on both axes | The ink can sit up to a pixel off its exact fractional position - invisible at a line's weight |
| A path with a half-pixel bleed at each end | Keeps fractions | The bleed is a second, invisible rule per arm, and doubles the ink where two bleeds overlap |

## Decision

`CellPixels` (`app/src/main/java/com/jupydroid/app/ui/terminal/CellPixels.kt`) is one cell's box on
the pixel grid: its four edges rounded once, its centre the integer middle, its light stroke
`max(1, round(width / 8))` px and its heavy stroke twice that, with a double line's two strokes a
light gap apart. Thickness is a share of the cell's **width on both axes**, so the two directions
carry one weight. The arms are rectangles from the cell's edge to the centre and past it far enough
to fill the joint the perpendicular arm makes, drawn as **one path** so the joint is painted once. A
rounded corner is one stroked path - arm, quarter circle, arm - whose circle sits in the corner's
quadrant with a radius of the centre to the nearest edge.

The block elements keep their fractions: a block is a share of its cell, and `GlyphInk.Filled` gained
`repeatsAcrossCells` (`left == 0 && right == 1`) so only a shape that spans the cell's width is drawn
once across a run - a span of `██` is one rectangle, a span of `▌▌` is not.

## The table, and what stays the font's

`CellGlyphs` holds the class as **weights, not shapes**: one entry per code point U+2500–257F, in the
order `up right down left`, each `0` none, `1` light, `2` heavy or `3` double - the four weights
Unicode's own names state per arm. The 121 arm entries were read from those names and checked against
`omalauncher@6b30eec9`'s `ARMS` table and against the names themselves, with no disagreement;
`BoxDrawingArmsTest` re-derives every arm from `Character.getName`, so a transcription slip fails a
build rather than a screen.

Two parts of the range are deliberately outside it. The **diagonals** U+2571–2573 join no neighbour,
so they keep ADR-0219's per-run scaling and the font's own ink. The **dash patterns** (U+2504–250B,
254C–254F) are drawn as the solid arms the table expresses: a dash is a second decision, and no flow
here prints one - the class's job is that lines meet, not that they are dashed.

## Consequences

- `CellPixelsTest` pins the geometry: an arm leaves the cell on its own edge, a horizontal stroke is
  as thick as a vertical one, a double line is two strokes with a light gap, and no arm leaves the
  cell.
- `TerminalBoxSeamsTest` proves it on the device: the committed splash's prompt-box left edge carries
  no background scanline from its first `┃` row to the border row's band, and a synthetic `╭──╮`
  meets the `│` below it. Both were red on the parent build (`SM-X216B`), at the row's first
  scanline.
- The ink of a box glyph can be a fraction of a pixel away from its exact position inside the cell.
  At a 1-2 px stroke that is not visible, and the join - which is what a person reads - is exact.
- On the tablet, `scripts/read_terminal_block_seams.py`'s `stroke_seam_px` - the narrowest blank
  scanline inside the frame's tallest thin stroke, which is the prompt box's left edge - reads **4**
  on the parent build's splash and **0** on this one, on every recorded frame of each run, with the
  pty given `columns=74 rows=25` on both sides; the rounded corners read as quarters of a circle in
  `00-rounded-box.png`.
- The class stays one entry point: `CellGlyphs.armsOf`/`arcOf` answer what to draw, `CellPixels` where.
