# JD-157 — OpenCode's TUI draws whole cells in a Space's terminal

Milestone: `M13.5` · State: open · Depends on: — · Closes: `GAP-245`

## Outcome

A person who runs a full-screen TUI such as OpenCode in a Space's terminal reads whole cells:
the logo's block glyphs join into its letters, the prompt box's border is a line rather than a
dashed row, the footer reads `ctrl+p commands`, and a spinner leaves no stray cells behind.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | A TUI's first frame is drawn with its glyphs inside their cells; no cell shows a neighbour's ink. |
| Empty (with actionable CTA) | A screen with no block or box glyphs is pixel-identical to today's (ordinary text runs are unchanged). |
| Error (cause + recovery / retry) | A glyph the terminal's monospace family lacks is drawn by its fallback inside the cells it was measured for; a run's ink never crosses a cell boundary and never leaves a background seam between two block cells. |
| Success | OpenCode 1.19.3's splash on the tablet: the logo's `█`/`▀`/`▄` cells join, the box's `┃`/`▀` border is continuous, and the footer row reads `tab agents  ctrl+p commands` with the last `s` in the last column. |
| Persisted after kill & relaunch | Nothing is stored: relaunching opencode redraws the same cells from its own frame. |
| Layouts & accessibility | Both the two-pane and one-pane terminals (the grid is measured from the container); the per-row `Text` semantics layer is unchanged, so TalkBack still reads every row. |
| Paired follow-up (only if intentionally narrower than the whole workflow) | The vertical seam between stacked block rows is measured in T2; if it survives the run scale the cell height's own decision is a follow-up `JD-NNN`. |

## Demo

On the arm64 tablet (`SM-X216B`), because no Space runs on x86_64
([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)):

1. Cold start on a build of this tree; open base's Space and its terminal.
2. Run `opencode` (already installed at `/usr/local/bin` by the earlier probe) and let the splash
   draw: screenshot and UI dump of the logo, the prompt box and the footer.
3. Type a question and press Enter; when the agent is working, screenshot and dump the spinner row
   and the footer again. If no provider answers, record that the spinner screen was not reached and
   say so in the commit body — the logo, the border and the footer are the three screens the report
   captured statically.
4. Measure the frame, not the claim: `scripts/read_terminal_block_seams.py` counts background
   columns inside the logo's block band and inside the box's border row (0 after the fix), and reads
   each terminal row's text from the dump (`ctrl+p commands` present).

Screenshots, dumps and `maestro.log` stay in the item's local evidence directory, gitignored ([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)). The
byte stream the screens were drawn from is a fixture under `scripts/testdata/`, because a frame the
tests assert on has to be reproducible.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | `packages/terminal/package.json` (`@xterm/xterm`) | The terminal is xterm.js; no renderer of its own is in the tree. |
| `vscode` | ABSENT | `package.json` (`@xterm/*`) | Same: the terminal is xterm.js, vendored as a package. |
| `vscode-jupyter` | ABSENT | `package.json` | No terminal renderer. |
| `intellij-community` | PARTIAL | `reference/research_repos/jediterm/ui/src/com/jediterm/terminal/ui/TerminalPanel.java` | Draws each run at `(x + startOffset) * charWidth` and centres a symbol that does not fill its cells; no scaling. |
| `termux-app` | FULL | `terminal-view/src/main/java/com/termux/view/TerminalRenderer.java` | Measures each code point and splits a run when the font's width disagrees with its wcwidth by >1%; then scales the run into its columns. |
| `winlator` | ABSENT | — | No terminal emulator. |
| the shipped rootfs | ABSENT | — | The image ships no terminal renderer; the client draws every cell. |

**Count:** 1 of 7 implements the whole rule (`termux-app`), 1 of 7 does half of it (`jediterm`
measures `charWidth('W')` and draws at that pitch but never scales a run), and 5 of 7 delegate to
xterm.js or have no terminal. Termux is the authoritative reference: `app/src/main/java/com/jupydroid/app/ui/terminal/TerminalCellMetrics.kt`
already takes its cell measurement from `TerminalRenderer`'s `mFontWidth`.

## Implementation inventory

### `termux-app@3df69d1d`

| Concern | Files |
|---|---|
| Domain model | `terminal-emulator/src/main/java/com/termux/terminal/TextStyle.java` |
| Port / protocol | — (renders `TerminalBuffer` directly) |
| Adapter | `terminal-view/src/main/java/com/termux/view/TerminalRenderer.java` |
| UI entry point | `TerminalView.onDraw` → `TerminalRenderer.render` |
| Persisted state | none |
| Empty / error / loading states | — |
| Accessibility specifics | `TerminalView` exposes the transcript, not the cells |
| Edge cases it handles | a wcwidth/font disagreement (`fontWidthMismatch`), the cursor's half of a wide glyph, reverse video |

The two lines that matter, `TerminalRenderer.drawTextRun`:

```java
mes = mes / mFontWidth;
if (Math.abs(mes - runWidthColumns) > 0.01) {
    canvas.save();
    canvas.scale(runWidthColumns / mes, 1.f);
```

and the run split in `render`, `:112`: `fontWidthMismatch = Math.abs(measuredCodePointWidth /
mFontWidth - codePointWcwidth) > 0.01` forces a run boundary where the font's advance for one code
point disagrees with its column count.

### `jediterm`

| Concern | Files |
|---|---|
| Domain model | `core/src/com/jediterm/terminal/model/CharBuffer.java` |
| Port / protocol | — |
| Adapter | `ui/src/com/jediterm/terminal/ui/TerminalPanel.java` |
| UI entry point | `TerminalPanel.paintComponent` |
| Persisted state | none |
| Empty / error / loading states | — |
| Accessibility specifics | none |
| Edge cases it handles | double-width characters (`shiftDwcToEnd`), a symbol narrower than its cells (centred) |

**Where the two disagree:** Termux scales a run to the columns it was measured for; JediTerm draws
at the cell pitch and lets the chosen font's natural advance decide where the glyph lands. On
Android the *fallback* font is not the chosen font, which is exactly the case Termux's scale exists
for. That disagreement is the decision this item makes.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Glyphs the monospace family lacks | `termux-app` → scale the run into its cells; `jediterm` → draw at pitch and hope | Scaling distorts a glyph the font drew at another advance; not scaling lets it drift out of its cells | Scale the run into its cells, as Termux does: one place, and it covers blocks, box drawing, braille spinners and emoji alike |
| Per-glyph drawing instead of a run | — | No drift at all | Loses run batching, and a combining mark or an emoji cluster stops shaping; the terminal is cell-addressed, the run is its natural unit |
| Bundle a terminal font with blocks and box drawing | — | Glyphs designed for a cell join exactly | A licence, an asset, and it changes every terminal's typeface; emoji, CJK and braille still fall back, so the class stays open |
| The vertical seam | `termux-app` → the row is `Paint.getFontSpacing()`; ours → JupyterLab's `1.3077` code line | Matching the font's own spacing changes the grid's rows (and every existing flow's row count) | Measure first: the run scale fixes every horizontal disagreement; the row height is a separate decision with its own evidence (T2) |
| Where the fix lives | — | — | One place: the function that turns a run into drawn ink (`TerminalCanvas.drawRun`'s text draw), not a per-glyph table |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A run drawn into its cells | `app/src/main/java/com/jupydroid/app/ui/terminal/TerminalCanvas.kt` (`drawRun`) draws at `cells * pitch` with no measure | `termux-app@3df69d1d terminal-view/.../TerminalRenderer.java:189-194` | **Absent**: GAP-092 recorded the omission on the premise that the shipped font agrees with its own pitch |
| The cell's pitch | `TerminalCellMetrics.kt` measures `"X"` in `FontFamily.Monospace` (DroidSansMono, 0.600 em) | same file, `mFontWidth` | Complete for the monospace face |
| The row's height | `codeTextStyle` → `CodeText.lineHeightFor` = 1.3077 em | `TerminalRenderer.java:44` `mFontLineSpacing = getFontSpacing()` | Differs; the effect is measured in T2 |
| A fallback glyph's advance | n/a | `TerminalRenderer.java:112` | **Absent**: measured 0.708 em for `U+2588` against a 0.600 em cell |

Measured on `SM-X216B` from the two reported screenshots (1920×1200) and the device's own fonts:
the cell is ≈14.7 px wide (0.600 em, em ≈24.5 px) and 31 px tall; `monospace` is DroidSansMono
alone and holds **no** block or box-drawing code point; the fallback `NotoSansSymbols-Subsetted`
gives `U+2588`/`U+2580` an advance of **0.708 em** with ink as wide as the advance and 1.213 em
tall; the logo's block inks are 16 px wide and step **17–18 px** - the fallback's advance, not the
cell's.

## Deviations

- The scale is Compose's `drawText` with a `scale` around the canvas, not AWT/text-run APIs: the
  seam (`drawRun`) is ours, the rule is Termux's.
- The vertical seam is not silently "fixed" by changing the terminal's line height: the type scale
  is shared with the editor (`CodeText`), and the change would move every grid's row count. It gets
  its own measurement and, if taken, its own ADR.
- **The fixture is a pty recording, not a `script(1)` typescript**: the image ships no util-linux
  `script` and busybox is built without the applet, so `scripts/record_terminal_stream.py` runs the
  program on a pty of its own and tees what it wrote. It is the same stream a terminal is handed.
- **The fixture reaches both test source sets through one Gradle resource root** rather than a copy:
  `app/build.gradle.kts` names `scripts/testdata/` as a resources directory for `test` and
  `androidTest`, so a JVM replay and a frame test read `/opencode-1.19.3/stream.bin` from the same
  file. The Gradle hook's `files` pattern names that path, which is what makes it a declared input.
- **The frame test lives in its own file, not in `TerminalCanvasTest`**: what it asserts is the run
  rule rather than the canvas's other drawing (backgrounds, cursor, grid reporting), and
  `TerminalCanvasTest` was 392 lines against the 500-line gate. The cursor's half of the rule -
  Termux's `invertCursorTextColor` repaint - stays there, where the cursor's own tests already are.
- **A block-run expectation is read as a pixel span, not as a gap count**: on the tablet the seams
  between block cells are dim antialiased pixel columns (`#262626`-`#444444`), never the background,
  so "no background column inside the band" is 0 before and after. The test asserts the frame's own
  facts instead: the ink begins in the cell that starts the letter (12.8 px late before the rule),
  the blank cell between two letters is blank (it held ink at 326-333), and the border's ink stops
  at its last cell (it reached 1203 against a cell ending at 1066).

## Open decisions

- **What the footer's two missing glyphs are.** Answered by T1's capture: opencode writes the footer
  as four runs at explicit columns (`tab `, `agents`, `ctrl+p `, `commands`) and the emulator holds
  all thirteen glyphs, which `OpencodeSplashReplayTest` pins. So the clipped `rl+p` in the report was
  opencode's own diff against a screen it believed it already knew, not cells this app lost; the run
  scale still removes the drift that could make a program's model disagree with the cells.
- **Whether the vertical seam is joined in this item.** Measured in T2 after the scale: block ink
  1.213 em in a 1.3077 em row leaves ≈2 px. Joined only by a row-height change, which is a separate
  decision.
- **What the seam measurement counts.** Not background columns inside the block band: the frame's
  seam pixels are dim (`#262626`–`#444444` in the report's screenshots), never the background
  `#0d0d0d`, so that count is 0 before *and* after. T3 measures the step between adjacent block
  cells against the cell pitch (17.4 px against 14.8 px before), and whether a cell's ink crosses its
  own right edge - both read off a real frame, and both different on the two sides of the fix.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — (the emulator's `TerminalGrid` already holds the right cells; this is drawing) |
| `data/fake` | — |
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/ui/terminal/TerminalCanvas.kt` (`drawRun`, `GlyphStyle.kt`'s text), `TerminalCellMetrics.kt` if the row height moves |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/terminal/…` for the replay (`TerminalEmulator` is pure Kotlin) |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/TerminalRunScaleTest.kt` - the frame test over the captured stream, with `OpencodeSplash.kt` replaying it at its own grid; `TerminalCanvasTest.kt` holds the cursor's half of the rule |
| `.maestro/` flow + `scripts/` driver | `.maestro/opencode-draws-whole-cells.yaml`, `scripts/opencode-draws-whole-cells-driver.sh`, `scripts/read_terminal_block_seams.py` (+ `_test.py`) |
| recorder | `scripts/record_terminal_stream.py` (+ `_test.py`) - runs on the Space's own python3, seeded by the driver |
| fixture | `scripts/testdata/opencode-1.19.3/` - the capture, its size, and how it was taken |

Every port gets a `Fake…` in `data/fake/`: no port changes here.

## Tasks

- [x] T1 — capture opencode 1.19.3's byte stream on the tablet at the terminal's real size, commit
  it as a fixture, and pin what the rows must hold with a JVM replay through `TerminalEmulator`
  (`OpencodeSplashReplayTest`). The frame test moved to T2: a red instrumented test committed on its
  own would leave the series broken, and T2 is where the drawing changes.
- [x] T2 — the frame test red first, then draw each run into the cells it was measured for (Termux's
  rule), in `drawRun`; measure the vertical seam and record the row-height decision. The rule - run
  boundaries split where a code point's own advance disagrees with its cells, and each run scaled
  into the columns it was measured for - gets its own ADR, since it reverses what `GAP-092` recorded
  (`docs/architecture.md`, section 11) and that entry is corrected when the item ships.
- [ ] T3 — the tablet demo and the seam measurement script; screenshots and dumps of the splash and
  (if a provider answers) the chat frame, rendered and looked at.

## Out of scope

- The terminal's key table, mouse reporting, reverse video and scrollback chrome: their own `GAP`s
  (`GAP-086`–`GAP-091`).
- Choosing a terminal typeface: `JD-147`'s design-system work owns type, and this item keeps
  `FontFamily.Monospace`.
- OpenCode itself: nothing in its configuration or its output is patched.
