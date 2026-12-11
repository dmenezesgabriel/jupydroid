# ADR-0228 — A glyph that must join its neighbour is drawn into its cell

Status: accepted
Date: 2026-12-11

## Context

The terminal's family is 0.600 em a glyph and holds no block element, so Android substitutes a
fallback whose advance is 0.708 em and whose ink for a full block is 1.213 em tall. A row is
`codeTextStyle`'s 1.3077 em. On `SM-X216B` that is a 31 px row whose block ink is 29 px, and a
14.81 px cell whose block ink is ~8 % narrower than its advance.

[ADR-0219](0219-a-runs-glyphs-are-scaled-into-the-cells-they-were-measured-for.md) scaled every run
into the columns it occupies, which put block art back in its cells, and recorded two seams it did
not close, as its own decision for another item: **2 px between one block row and the next**, because
the row is taller than the ink, and **~1 px dim between adjacent blocks of one row**, because the
fallback's ink is narrower than the advance it is scaled against.

`scripts/read_terminal_block_seams.py` reads both off a frame now, and reads them on the tablet's own
recorded splash (opencode 1.19.3, 74 × 25): `row_seam_px=2 cell_seam_px=1` beside `pitch_px=15
crossing_runs=0`. The instrumented test on the parent build reads the same frame at the pixel: the
logo's full block leaves the first scanline of its cell (y=186) and the seam sits at y=216, one
scanline inside the row boundary at 217.

Two mechanisms could close them.

| Option | Pro | Con |
|---|---|---|
| Lower the terminal's row height to the ink's 1.213 em | One measurement change; every glyph moves together | The seam has two directions and this closes one: ink still does not reach its advance sideways. `CodeText` is the editor's too, so the terminal needs a metric of its own. Every grid's row count moves - the whole screen's - for a font-internal number. And the ink's position inside a line box is the font's half-leading, so the row edge and the ink edge agree only if the two numbers agree exactly |
| Draw the class into its cell rectangle (chosen) | Closes both directions exactly: `█` **is** the cell, so adjacent cells share an edge and stacked rows share a scanline | The glyph is drawn at a scale its designer did not choose; a table must exist for the range |

## Decision drivers

- The class is **closed and named by Unicode**: Box Drawing U+2500–257F and Block Elements
  U+2580–259F, 160 code points. A table over a closed set is not "extended as each failure
  surfaces" - the distinction AGENTS.md draws between one mechanism and patch accumulation.
- Every implementation that meets this problem where the font is not the terminal's draws the class:
  xterm.js's WebGL addon through `customGlyphs` - which VS Code exposes as
  `terminal.integrated.customGlyphs`, default true, naming both ranges and saying it "will typically
  result in better rendering with continuous lines, even when line height and letter spacing is
  used" (`vscode@3f3380c6
  src/vs/workbench/contrib/terminal/common/terminalConfiguration.ts:574-585`, created at
  `.../browser/xterm/xtermTerminal.ts:935`) - and `omalauncher@6b30eec9`'s `BoxDrawing.kt`, which
  fills `w × cellHeight` and whose own comment traces the technique to foot and Ghostty.
- Thin strokes must stay thin: `│` and `─` are meant to be a hairline, not a filled cell. An arm
  table with a light stroke at an eighth of the cell and heavy at twice that keeps them, which is
  what the earlier option table's objection ("it would thicken `│` and `─`") assumed a naive fill
  would not.

## Decision

1. **A code point whose ink must join its neighbour is drawn as shapes in its own cell**, by
   `CellGlyphs` (`app/src/main/java/com/jupydroid/app/ui/terminal/CellGlyphs.kt`), in fractions of
   the cell so one table serves every device and font size. Block Elements are this change; the Box
   Drawing range follows in the item's second task, through the same entry point.
2. **A run boundary is also an ink boundary.** `RowRuns.runAt` splits where a glyph's ink is the
   terminal's to draw and its neighbour's is the font's, so an ink run never takes the horizontal
   scaling a text run takes - the same reason ADR-0219 splits at a width disagreement.
3. **A span of like shapes is one rectangle.** A cell's edge falls on a fractional pixel column -
   18 × 14.81 px is 266.64 - so two rectangles that abut there cover part of it each, and drawing
   them one glyph at a time repaints the very dim column this rule exists to remove. Consecutive
   glyphs of a run whose inks are equal are therefore drawn as one rectangle, and a span of one -
   every box-drawing stroke - is drawn exactly as it would be.
4. **The cursor repaints through the same shapes.** `drawCursor` inverts the cell's ink in the run's
   back colour; a block under the cursor is therefore drawn as the block it is.
5. **The row height does not move.** The grid's row count is a property of the terminal's font size
   and the pane's height, shared with the editor's code lines, and it is not this item's to change.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Draw the class into its cell (chosen) | Exact in both directions; no row count moves; one entry point answers the whole class | A table per range, and the glyph is not the font's |
| Move the row height | One number | One direction only; moves every grid's row count and the editor's metric with it |
| Bundle a terminal font whose blocks and box glyphs are cell-sized | No table; the font does the joining | A licence and an asset, it changes every terminal's typeface, the fallback still serves emoji, CJK and braille, and it does not fix a documented face's ink-to-advance side bearings |
| Keep the scale and accept the seams | Nothing to write | The report is the seams: a logo whose rows stand apart and a border drawn as a band of dashes |

## Consequences

- The committed splash's logo is the proof: the full block reaches its cell's first and last
  scanlines, and the boundary between two stacked rows carries no background scanline
  (`TerminalBlockSeamsTest`, red first on `SM-X216B`).
- The box-drawing range followed through the same entry point, its strokes laid out on whole pixels
  so two cells' lines meet on one scanline ([ADR-0229](0229-a-box-drawing-stroke-is-laid-out-on-whole-pixels.md));
  on the same device the splash's prompt-box left edge reads as one line where the parent build broke
  it into a segment per row (`TerminalBoxSeamsTest`).
- `CellGlyphsTest` holds the table: the full block is `[0,1]²`, halves, eighths, shades at a quarter
  to three quarters, the ten quadrant blocks, and nothing outside the cell.
- Ordinary text is untouched: `TerminalRunScaleTest`'s own readings still pass, and a run of ASCII
  takes the unscaled path it always did.
- **Residual, recorded rather than claimed fixed:** braille (U+2800–28FF), emoji and every other wide
  or fallback glyph keep ADR-0219's per-run scaling; they are not a joining class, so a seam there is
  not a defect. The class is always drawn by the terminal, even if a future font held the glyph -
  omalauncher lets the font win in that case, and on this device's family no such branch could ever
  run.
- **The horizontal seam is reported by the device frame, not by a pixel test.** A test that sampled
  the committed splash's junctions passed on the parent build too - the parent draws a whole run as
  text, and the fallback's glyphs inside one run already touch - so it would have been a test that
  could not fail, and it was not kept. What the tablet's frame shows instead, on the logo's full-block
  row: the junction between two equal blocks read **90** of its ink's **102** before and reads **102**
  now, because one span is one rectangle and the junction is interior; a junction between two
  *different* shapes (`█` beside `▀`) keeps one antialiased column at **99** of 102, since two shapes
  cannot be one rectangle. `cell_seam_px` counts the sub-cell gaps inside the block band, stays 1 on
  both sides, and is not the reading this rests on; the span merge is what takes every interior edge
  out of a run.
- ADR-0219's consequence that the 2 px seam "is the row height … its own decision" is answered here:
  the row height was not moved, and the seam is closed by the glyph's ink instead.
