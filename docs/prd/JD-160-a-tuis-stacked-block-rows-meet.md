# JD-160 — A TUI's stacked block rows meet

Milestone: `M13.5` · State: in-progress · Depends on: JD-157 · Closes: —

## Outcome

A terminal screen whose glyphs are drawn as ink that joins — a TUI's logo, its prompt box, a
progress bar — reads as one shape: adjacent block cells have no seam inside a row, and stacked block
rows have no seam between them, while the grid's row count and every ordinary glyph stay exactly as
they were.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | `—` (drawing only; a screen is drawn once the pty has written it) |
| Empty (with actionable CTA) | `—` |
| Error (cause + recovery / retry) | `—` |
| Success | blocks adjacent in a row and stacked between rows carry no background pixel between them; box-drawing strokes join; a half block above its opposite half joins |
| Persisted after kill & relaunch | the frame is the program's own output, so a relaunch that runs the same program draws the same joined frame; nothing new is stored |
| Layouts & accessibility | phone one-pane and tablet two-pane unchanged; the transparent per-row `Text` still carries the glyphs for TalkBack, so a block is still announced as a character |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Run on **`SM-X216B`**, by the agent driving the real app (`adb` + Maestro), as `AGENTS.md` rule 2 and
the standing demo rule require; the emulator cannot stand in, because it has no rootfs and its
fallback font may not hold the same glyphs.

1. Install the build under test with `adb install -r` (never a Gradle `connected` task: it would wipe
   the tablet's Spaces), and read the installed APK's `DEBUGGABLE` flag first.
2. `EVIDENCE_ROOT=<local evidence dir>/before scripts/opencode-draws-whole-cells-driver.sh` on the
   build of the parent commit: it installs that build, opens base's terminal, starts opencode under
   `scripts/record_terminal_stream.py`, and takes a frame and a UI dump every 4 s. `01-splash.png`
   is the frame; `capture-size.txt` is the grid the pty was given (74×25).
3. `python3 scripts/read_terminal_block_seams.py` on that frame: `row_seam_px` is the gap between the
   logo's two stacked block rows at a stem column, `cell_seam_px` the gap between two adjacent block
   cells in one band. Record both.
4. Repeat steps 2–3 with the build of this item: both readings are 0, and `capture-size.txt` still
   reads 74×25 — the row count is unchanged, because nothing in the grid's arithmetic moves.
5. Read one grid-driven flow that resizes the grid (`terminal-ime-resize-keyboard-hidden` /
   `-open`) and confirm the rows it reports are the same before and after: a row-height change would
   move them, and this item must not.
6. View the frames, not only the numbers: the logo's letters read as letters, the prompt box's border
   is one band, and the box's left edge is one line.

Evidence (frames, dumps, `maestro.log`, `logcat`) stays local and is never committed (ADR-0132).

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e6906` | FULL, through xterm.js | `packages/terminal/package.json` (`@xterm/xterm ~6.0.0`, `@xterm/addon-webgl ~0.19.0`) | the WebGL renderer's `customGlyphs` option draws box drawing and block elements itself instead of taking them from the font |
| `vscode@3f3380c6` | FULL, through xterm.js | `src/vs/workbench/contrib/terminal/browser/xterm/xtermTerminal.ts:896-936`, `src/vs/workbench/contrib/terminal/common/terminalConfiguration.ts:574-585` | `terminal.integrated.customGlyphs` (default true) is handed to the WebGL addon, whose own description names Box Drawing U+2500–257F and Block Elements U+2580–259F and says it is "typically … better rendering with continuous lines, even when line height and letter spacing is used" |
| `vscode-jupyter@f01d80ca` | ABSENT as its own mechanism | `src/kernels/` — it draws no terminal | it hosts notebooks; the terminal it embeds is VS Code's |
| `intellij-community@406a27a8` | ABSENT | `plugins/terminal` → JediTerm's `TerminalPanel` | glyphs are drawn from the font (`gfx.drawChars`); no code point is special-cased |
| `jediterm@377b76e6` | ABSENT | `ui/src/com/jediterm/terminal/ui/TerminalPanel.java:1346-1384` | `drawChars` draws every run from the font at the font's own metrics |
| `termux-app@3df69d1d` | ABSENT | `terminal-view/src/main/java/com/termux/view/TerminalRenderer.java:112-236` | draws from the font; scales a run whose advance disagrees with its columns, which is ADR-0219's rule, but never draws a glyph itself |
| `winlator@fb66541b` | ABSENT | `app/src/main/java/` — no terminal surface | a Wine front end; the programs it runs draw into the guest's window |
| `omalauncher@6b30eec9` | FULL | `app/src/main/kotlin/dev/omalauncher/ui/terminal/BoxDrawing.kt`, `NativeTerminalView.kt:379,513` | `BoxDrawing.handles` covers U+2500–257F (arm table, light/heavy/double), the four rounded corners (arcs) and U+2580–259F; `draw` fills the cell rect `w × cellHeight`, and the cursor's inverted repaint takes the same path |
| the shipped rootfs | n/a | — | draws nothing; it is the programs' output that the terminal renders |

**Count:** 3 of 8 implement it (jupyterlab and vscode through xterm.js, omalauncher directly); every
native/desktop-class terminal here but those three leaves the class to the font. That split is the
decision: the mechanism is the industry's answer where the font is not the terminal's, and on Android
the fallback font is never the terminal's.

## Implementation inventory

### omalauncher@6b30eec9a1ce85c5ef17422e71858267191f9608

| Concern | Files |
|---|---|
| Domain model | `app/src/main/kotlin/dev/omalauncher/ui/terminal/BoxDrawing.kt` — `ARMS` (`2500`–`257F`, up/right/down/left, 0 none · 1 light · 2 heavy · 3 double), `arc` for `256D`–`2570`, `block` for `2580`–`259F` |
| Port / protocol | none: the emulator hands code points to the view |
| Adapter | `NativeTerminalView.kt:379` (glyph atlas) and `:513` (cursor repaint) call `BoxDrawing.draw(canvas, cp, cellLeft, 0f, cellWidth, cellHeight, paint)` |
| UI entry point | `NativeTerminalView.drawRow` / `newGlyph` |
| Persisted state | none |
| Empty / error / loading states | none |
| Accessibility specifics | none read; the glyph's text stays in the row's cells |
| Edge cases it handles | stroke widths derived from the cell (`light = max(1, round(w/8))`, `heavy = 2 × light`), double lines as two strokes with a gap, dash patterns, the four rounded corners, shades as alpha, quadrants as four cells, and a font that *does* hold the glyph (`text == null` draws it itself, otherwise the font's glyph wins) |

### vscode@3f3380c668d07649b953eb8278354b2f263ea6ff (the mechanism is xterm.js's, as this tree uses it)

| Concern | Files |
|---|---|
| Domain model | xterm.js's WebGL addon (a dependency, not vendored here) |
| Port / protocol | the `customGlyphs` option, created at `xtermTerminal.ts:935` |
| Adapter | `xtermTerminal.ts:896-936`, `terminalConfiguration.ts:574-585` |
| UI entry point | the terminal pane |
| Persisted state | the setting only |
| Empty / error / loading states | — |
| Accessibility specifics | — |
| Edge cases it handles | the option is only honoured with GPU acceleration, which is why VS Code says it "only works when" `terminal.integrated.gpuAcceleration` is enabled |

### The disagreement the item has to settle

xterm.js and omalauncher draw the class themselves **when the font cannot do it better** —
omalauncher still lets the font win when it holds the glyph. Termux and JediTerm never draw, and pay
for it with the font's own line box. Our font does not hold these glyphs at all on `SM-X216B`, so the
"font wins" branch is dead code for us; the choice that remains is whether the row height or the
glyph's own ink is what closes the seam.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the seam is closed | omalauncher, xterm.js → the glyph's ink fills its cell rect; termux, jediterm → the font's ink inside the line box | drawing moves `│`/`─` off the font's shapes | draw the class into its cell: it closes the horizontal seam the font leaves too, and the arm table keeps thin strokes thin |
| Row height | this repo today → `codeTextStyle`'s 1.3077 em, shared with the editor | one measurement change, but it cannot close the side-bearing seam and it moves every grid's row count | declined; measured on the tablet's frames |
| Which ranges | xterm.js → box drawing, blocks, braille, powerline, progress, git symbols, legacy computing; omalauncher → box drawing + blocks | breadth against a table per range | U+2500–257F and U+2580–259F: the ranges whose ink must join. Braille and emoji do not join and keep ADR-0219's scaling |
| How a run is split | ADR-0219 → a style change or a width disagreement | a block glyph sharing a run with a space would be scaled as text | one more boundary: a code point drawn as ink never shares a run with one drawn from the font |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A run drawn into its columns | `ui/terminal/TerminalCanvas.kt` (`drawIntoColumns`), `TerminalGlyphAdvances.kt` | `termux-app@3df69d1d TerminalRenderer.java:112-236` | complete (ADR-0219) |
| Glyph ink drawn by the terminal | absent | `omalauncher@6b30eec9 BoxDrawing.kt` | **absent**: the class comes from the fallback at 0.708 em and its 1.213 em ink sits inside a 1.3077 em row |
| Seams between block cells | `tui-block` seam recorded in ADR-0219 | xterm.js `customGlyphs`; `BoxDrawing.draw` | present and partial: the class lands in its cells (ADR-0219) but its ink does not fill them |
| Row height | `theme/CodeText.kt` (`lineHeightFor`) | `jediterm TerminalPanel` (`getCharHeight`) | complete, and deliberately shared with the editor |
| Braille and emoji | `TerminalGlyphAdvances` scaling | xterm.js draws braille too | deviation recorded here: they are not a joining class |

## Deviations

- **Braille (U+2800–28FF) stays scaled from the font.** A braille spinner's dots do not need to join a
  neighbour's, and the fallback's dot placement is legible; drawing it would be a second table for no
  visible gain.
- **Powerline, progress and private-use glyphs stay absent**, as they are today: no flow in this repo
  prints them, and xterm.js's coverage of them is a font replacement problem, not a seam.
- **The class is always drawn by the terminal**, even if a font held the glyph. omalauncher prefers
  the font when it has one (`text == null`); xterm.js does not, and on `SM-X216B` the family holds no
  block element at all, so such a branch could never run on this device - a preference no reading can
  exercise is not written.

## Open decisions

Settled by [ADR-0228](../adr/0228-a-glyph-that-must-join-its-neighbour-is-drawn-into-its-cell.md):

1. The glyph's ink, not the row height: the seam has two directions and the row count is the
   editor's metric too.
2. The run split is a third boundary in `RowRuns.runAt`, beside the style change and the width
   disagreement.
3. Which ranges: Block Elements now, Box Drawing in T2; braille, emoji and private-use glyphs keep
   ADR-0219's scaling. The horizontal seam is closed by construction and reported by the device
   measurement, since no pixel test could fail on it.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — (a drawing rule, not an app domain type) |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `ui/terminal/CellGlyphs.kt` (new: the table and its shapes), `ui/terminal/TerminalCanvas.kt` (run boundary, ink drawing, cursor repaint) |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/ui/terminal/CellGlyphsTest.kt` |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/TerminalBlockSeamsTest.kt` (pixels of the committed splash) |
| `.maestro/` flow + `scripts/` driver | `scripts/opencode-draws-whole-cells-driver.sh` (existing) and `scripts/read_terminal_block_seams.py`, extended with `row_seam_px` and `cell_seam_px` |

## Tasks

- [x] T1 — The block half (U+2580–259F) is drawn into its cell, and the seam between stacked rows and
      between adjacent cells is closed. `CellGlyphs` holds the table and `GlyphInk.Filled`; the run
      walk gains the ink boundary; `drawRun` and `drawCursor` draw the shapes. Red first:
      `CellGlyphsTest` (JVM) and `TerminalBlockSeamsTest` (pixels of the splash, on the tablet);
      `read_terminal_block_seams.py` gains its two readings, red first on a synthetic seam. Demo:
      the splash before and after, row count unchanged.
- [ ] T2 — The box-drawing half (U+2500–257F) joins: the arm table, light at an eighth of the cell,
      heavy at twice that, double as two strokes with a gap, the four rounded corners as arcs. Demo:
      the prompt box's left edge and its bottom border are continuous; the item ships here.

## Out of scope

- Braille, powerline, progress and private-use glyphs (deviations above).
- The row height and the editor's code line metrics: unchanged, and a separate item if ever wanted.
- The emulator's `wcwidth` table and the model: untouched; only the drawing changes.
- Dotted and dashed box-drawing patterns (`2564`–`2567`, `256A`–`256C`, `2570`–`2573`) beyond what the
  arm table expresses: the arm table's class covers them as solid arms where the font would dash, and
  a dash pattern is a second decision no flow here asks for.
