# ADR-0243 — A block's edge is laid on the whole-pixel cell grid

Status: accepted
Date: 2026-12-29

## Context

[ADR-0228](0228-a-glyph-that-must-join-its-neighbour-is-drawn-into-its-cell.md) had the terminal
draw the block elements (U+2580–259F) and [ADR-0229](0229-a-box-drawing-stroke-is-laid-out-on-whole-pixels.md)
put box drawing on whole pixels, but left the block half in fractions of the cell: "a block is a
share of its cell". A phone's cell is 23.26 x 47.25 px at 420 dpi and a tablet's is 14.81 x 30.77 px
at 240 dpi, so a cell edge falls inside a pixel column. Two rectangles meeting there - a `█` beside
a `▀`, or a shadow background panel beside a block - each cover part of the same column; sequential
drawing composites them to about 0.75 of the ink, and the wordmark draws as letters crossed by
vertical hairlines. The seam is the same class ADR-0229 removed from box strokes, and on
opencode's splash a phone in portrait showed it at every `█`/`▀` junction.

The row height is whole pixels (`codeTextStyle`'s line height converted at the density), so stacked
blocks met horizontally; the columns did not, and neither did the shape fractions inside a cell.

## Decision drivers

- A join is one edge, not two partial ones: neighbouring cells, different shapes in one row, and a
  run's background panel must name the same pixel column.
- The block table is a share of the cell, so the shape is still a fraction; only the cell's pixel
  box and each shape's edge are rounded once at draw time.
- The cell is measured per device and font size, so the rounding is computed from that cell's
  pixel box, never from a constant.

## Decision

`CellPixels.covering(startColumn, cellCount, row, cell)` builds the pixel box of a run of cells from
the integer column and row indices, so two runs meeting at a column or row compute the same rounded
edge. `CellPixels.inkRects(shapes)` maps each `GlyphInk.Filled` fraction to whole-pixel edges inside
that box. `InkDrawing` draws every block panel and shape through those rectangles, `TerminalCanvas`
draws each run's background panel and the block cursor through the same covering box, and
box-drawing glyphs use the same cell box so the whole ink class shares one pixel grid. The span
merge of equal shapes stays: it removes the interior edges of a run.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave the fractions, as ADR-0229's block half did | Exact sub-pixel share | The join is an antialiased composite at a fractional column; visible seams on a phone splash |
| Whole-pixel cell boxes and shape edges (chosen) | Every join names one integer column; the background panel and block ink agree; one pixel grid for the whole ink class | A shape can sit up to half a pixel off its exact fraction - invisible at block-cell scale |
| Bundle a cell-width font | No geometry table | Changes every terminal's typeface, and leaves emoji, CJK and fallback glyphs outside it |

## Consequences

- `CellPixelsTest` pins that every block shape's edges are whole pixels and that adjacent cells and
  a `█` beside a `▀` share one boundary column; `TerminalBlockSeamsTest` reads the committed
  splash's top bar and finds no dim scanline at the shape junctions.
- The box-drawing pixel grid from ADR-0229 is reused, not duplicated; box glyphs, blocks, their
  backgrounds and the cursor all come from `CellPixels`.
- Ordinary glyphs, their run scaling and their positions keep ADR-0219's behaviour.
