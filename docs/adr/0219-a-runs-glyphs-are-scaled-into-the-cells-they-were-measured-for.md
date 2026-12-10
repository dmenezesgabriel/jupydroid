# ADR-0219 — A run's glyphs are scaled into the cells their advance was measured for

Status: accepted
Date: 2026-12-10

## Context

The terminal's font family is `FontFamily.Monospace`, whose glyphs advance **0.600 em** - the cell
is 14.81 px on `SM-X216B`. That family holds no block or box-drawing code point, so Android draws
`█`, `▀`, `┃` and braille spinners from a fallback whose advance is **0.708 em**, 17.35 px. Drawn at
one cell per column, every such glyph lands 2.5 px further right than the one before it: across
opencode 1.19.3's logo, 38 columns wide, a letter's blocks end **six cells** from where the grid put
them, so the letters overlap and read as separate squares. The prompt box's border draws the same
step, one 17.35 px dash per cell.

`TerminalRenderer` (`termux-app@3df69d1d
terminal-view/src/main/java/com/termux/view/TerminalRenderer.java`) answers this in two places that
belong together: `render` ends a run where a code point's measured advance disagrees with its
`wcwidth` by more than 1 % (`fontWidthMismatch`), and `drawTextRun` scales the run horizontally when
its measured width in columns disagrees with the columns it occupies:
`mes = mes / mFontWidth; if (Math.abs(mes - runWidthColumns) > 0.01) canvas.scale(runWidthColumns / mes, 1.f)`.

`GAP-092` recorded that scale as absent, on the premise that "the shipped font is monospace and
agrees with its own pitch". The premise is true of the family and false of the glyphs the family
does not hold, which is every glyph a TUI draws its frame with.

## Decision

1. **A run boundary is a style change or a width disagreement.** `RowRuns.runAt` ends a run where
   `TerminalGlyphAdvances.fillsItsCells` changes - a code point whose measured advance differs from
   `wcwidth * pitch` by more than 5 %. 5 % rather than Termux's 1 %: a Compose layout's width is
   read off whole pixels where a `Paint` measures floats, and 5 % is still a quarter of the 18 %
   disagreement a fallback glyph carries. Splitting matters: a run holding spaces and blocks
   together cannot be scaled as one, because scaling spaces into the blocks' width would move every
   block after the first space off its column.
2. **A run is drawn into the columns it was measured for.** `drawIntoColumns` measures the run's
   own width by summing its glyphs' advances and, when that differs from `columns * pitch` by more
   than 1 %, draws the text through `scale(columns / measuredColumns, 1f, pivot = the run's left
   edge)`. A run whose glyphs agree with the pitch - every ASCII run - takes the unscaled path, so a
   screen with no fallback glyph is drawn exactly as it was.
3. **The advance table is remembered, not measured per frame.** `TerminalGlyphAdvances` measures
   each code point once (two layouts of repeated glyphs, the difference cancelling a Compose
   layout's whole-pixel rounding - the technique `terminalCellMetrics` already uses for the pitch),
   and `TerminalPaneBody` remembers one above `key(state.redraw)`: a frame of the splash holds ~60
   distinct code points, and a table rebuilt per output chunk would re-measure the whole screen for
   every spinner tick.
4. **The block cursor draws through the same rule.** `invertCursorTextColor` repaints the glyph
   under the cursor in the run's back colour; unscaled, that repaint painted the first pixels of the
   cell beside it, so moving the cursor changed a glyph it never sat on.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Scale each run into its columns (chosen) | One rule, in the one function that turns a run into ink; covers block art, box drawing, braille and emoji alike | A glyph is drawn at a scale its designer did not choose |
| Draw at the cell pitch and let the font decide (JediTerm's `TerminalPanel`) | No transform | Exactly the defect: on Android the fallback is not the chosen font, so its advance is not the cell's |
| Bundle a terminal font whose blocks are cell-width | Blocks join pixel-exactly | A licence and an asset, and it changes every terminal's typeface; emoji, CJK and braille still fall back, so the class stays open |
| Draw block and box-drawing characters as rectangles, per glyph | Exact cells for the glyphs that matter most | A table per glyph class, extended as each failure surfaces - patch accumulation - and it would thicken `│` and `─`, whose ink is meant to be narrow |

## Consequences

- Ordinary text is untouched: it measures its own columns and takes the unscaled path
  (`TerminalRunScaleTest.ordinaryTextKeepsTheCellPitch`).
- Block art lands in its cells: a block that begins a letter starts at its own cell's left edge, the
  blank cell between two letters stays blank, and the border stops at its last cell
  (`TerminalRunScaleTest`), each measured red first on `SM-X216B` - the blank cell carried ink at
  x=326-333, the border's ink reached x=1203 against a last cell ending at 1066, and the letter at
  column 23 drew nothing in its first 3 px although its cell starts at 340.
- The block cursor's repaint is scaled with the run it sits in, so moving the cursor no longer
  changes a glyph in the cell beside it
  (`TerminalCanvasTest.theCursorRepaintsOnlyTheCellItSitsOn`).
- **Residual seams are recorded, not claimed fixed.** The fallback's ink is ~8 % narrower than its
  advance, so after the scale adjacent blocks in one band keep a ~1 px antialiased seam (measured
  dim, `#262626`-`#444444`, never the background). Between stacked block rows a **2 px** seam
  remains for a different reason: the row is `codeTextStyle`'s 1.3077 em (31 px) while the block's
  ink is 1.213 em (29 px). That is the row height, shared with the editor's code lines, and moving
  it changes every grid's row count - its own decision, with its own measurement, not this one.
- `GAP-092`'s sentence that the per-run measure-and-scale "stays absent" is corrected when the item
  that carries this ships; what it says about the pitch itself stays true.
- The reference is read, not vendored: the rule is Termux's, the seam (`drawIntoColumns`) is ours,
  and a Compose `TextLayoutResult` plus a canvas transform replaces AWT's `drawTextRun`.
