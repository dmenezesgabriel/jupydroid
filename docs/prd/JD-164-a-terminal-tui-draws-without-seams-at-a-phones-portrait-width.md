# JD-164 — A terminal TUI draws without seams at a phone's portrait width

Milestone: `M14` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships
> ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

opencode's splash in a Space terminal shows no seam between block shapes, run backgrounds or the
cursor on the maintainer's real phone at its own portrait grid, and the same frame in landscape;
its frames are read with `scripts/read_terminal_block_seams.py`, which finds `row_seam_px=0`,
`cell_seam_px=0` and `stroke_seam_px=0` in both orientations.

## Completeness & UX states

This item verifies an existing screen, so it adds no state to the app.

| Dimension | Expected behavior |
|---|---|
| Loading | Unchanged: opencode's own splash after the Space terminal starts it |
| Empty (with actionable CTA) | Unchanged: opencode's launcher and prompt box |
| Error (cause + recovery / retry) | Unchanged: opencode's own errors render in its grid |
| Success | Splash blocks, prompt background and cursor meet with no gap at the phone's grid |
| Persisted after kill & relaunch | Unchanged: the Space and its installed opencode survive |
| Layouts & accessibility | Phone portrait `38 x 29` and landscape `79 x 6` pty grids; dark theme |
| Paired follow-up (only if intentionally narrower than the whole workflow) | — |

## Demo

Run on the maintainer's phone `RQCT501G3WN` (`SM-G781B`, portrait `1080x2400` at `480 dpi`) with a
separate package beside the release app, never touching `com.jupydroid.app` or user 150.

1. Apply the local, uncommitted debug-build applicationId suffix edit (a separate package
   beside the release app) and build
   `devjob scripts/gradlew-jbr :app:assembleDebug`, and install with
   `adb -s RQCT501G3WN install --no-incremental -r --user 0 app-debug.apk`.
2. In a scratch Space of its own, install opencode 1.19.3 from its terminal with the seeded
   `.maestro/fixtures/opencode-install.sh`.
3. In portrait and landscape, type the calibration row of twenty `|` glyphs, record the pty's
   `os.get_terminal_size(0)` answer, then run `opencode` and capture the calibration screenshot,
   the splash screenshot and the UI dump of the same moment.
4. Read each frame with
   `python3 scripts/read_terminal_block_seams.py --frame 02-splash.png --dump splash.xml --calibration 00-pitch.png`;
   both orientations must print `row_seam_px=0`, `cell_seam_px=0` and `stroke_seam_px=0`.
5. Uninstall only the scratch test package with `--user 0`, restore the rotation settings read
   first, and confirm `com.jupydroid.app` keeps
   `firstInstallTime=2026-11-24 10:13:21`, `lastUpdateTime=2026-12-08 19:58:10`.

A scratch copy of `scripts/opencode-narrow-screens-driver.sh` and the four narrow-screen flows is
made outside the repository for the phone (the committed driver refuses a non-tablet model and sets
`wm size`/`wm density` to simulate a phone).

## Who else implements this

Not an inventory item: no capability or drawing rule is added. The renderer's block, box and
background geometry already exists ([ADR-0228](../adr/0228-a-glyph-that-must-join-its-neighbour-is-drawn-into-its-cell.md),
[ADR-0229](../adr/0229-a-box-drawing-stroke-is-laid-out-on-whole-pixels.md),
[ADR-0243](../adr/0243-a-blocks-edge-is-laid-on-the-whole-pixel-cell-grid.md)); this item
re-measures it at a real phone's narrower width.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the phone proof runs | Simulate the phone with `wm size`/`wm density` on the tablet; run it on the real phone | Simulation cannot change the phone's real density and cell width; the phone holds the release app, so a suffix package is needed | **the real phone**, beside the release app, portrait and landscape |
| Reader on a seam-free frame | Leave the reader as ADR-0228 wrote it; repair it test-first | The old reader chooses the stems row by run count, where a seam-free top bar merges into one run, and crashes with `no median for empty data`; it also calls the font leading under a text line a row seam | **repair the reader**: choose the band by total ink, read a joined run's width over its cells, and accept only a block-sized neighbour as a stacked seam |

## Gap analysis — what we already have vs the references

| Concern | Ours today | Needed | Gap |
|---|---|---|---|
| Whole-pixel block ink, backgrounds and cursor | `CellPixels.covering` / `inkRects` used by `InkDrawing` and `TerminalCanvas` | No renderer change | complete; verified on the phone by this item |
| Seam reader on a seam-free frame | selects the densest row by run count; `block_step_px` assumes separate cells; `row_seam_px` treats any neighbouring ink as a block row | Read a joined run and reject text lines | absent; repaired in `scripts/read_terminal_block_seams.py` with tests in `scripts/read_terminal_block_seams_test.py` |

## Deviations

- The committed `scripts/opencode-narrow-screens-driver.sh` stays tablet-only and is not edited;
  the phone run uses a patched scratch copy outside the repository.
- The tablet non-regression check uses the tablet's installed `com.jupydroid.app` because this item
  changes no app code; no test package is installed on the tablet.

## Surface

| Layer | Files |
|---|---|
| `scripts/` | `scripts/read_terminal_block_seams.py`, `scripts/read_terminal_block_seams_test.py` |
| docs | this PRD, `docs/backlog.md` |
| app | none |

## Tasks

- [x] T1 — the seam reader reads a joined block run and ignores a text line's leading as a stacked
  seam, red then green in `scripts/read_terminal_block_seams_test.py`. Commit `fix(scripts)`.
- [x] T2 — this PRD, and the row is in progress. Commit `docs(prd)`.
- [x] T3 — the phone portrait and landscape frames read by the reader with no seam; the tablet
  frames re-read with no seam.
- [x] T4 — the row flips to `shipped` and this PRD is deleted (ADR-0001). Commit `docs(backlog)`.

## Out of scope

- Any terminal renderer change: the phone frames show no seam, so no drawing rule moves.
- Changing `scripts/opencode-narrow-screens-driver.sh` to support a phone; its tablet contract and
  simulation modes stay as they are.
