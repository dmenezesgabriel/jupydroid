# JD-115 — A notebook draws only what is on screen, and each output once

Milestone: `M13` · State: open · Depends on: — · Closes: GAP-220, GAP-221

## Outcome

Scrolling a notebook costs what the screen shows rather than what the document holds, and a
keystroke costs its own cell rather than the whole notebook: every output is rendered once per
change and shared by the frame that draws it, the headings walk and search, and a cell outside the
viewport is never composed.

### Completeness & UX states (required for user-facing `JD-NNN` items)

The repair changes what the notebook *costs*, not what it *shows*, so every row is "unchanged, and
must be shown unchanged".

| Dimension | Expected behavior |
|---|---|
| Loading | A notebook that has not been read still draws `Loading…`; a cell entering the viewport composes its outputs in the same frame it does today |
| Empty (with actionable CTA) | A notebook with no cells still ends in the `Code`/`Markdown` footer rows |
| Error (cause + recovery / retry) | `state.error` still replaces the document, `saveFailure` still banners over it, and a truncated image or empty markup still falls through to the next mime rather than drawing blank |
| Success | Every output draws exactly as today: text with its SGR colours and find highlights, images at their own or stated width, `text/html`/`text/markdown` through `RichText`, the 50-output cap and the line windows unchanged |
| Persisted after kill & relaunch | Nothing new is persisted. Outputs come from the file, as today; the memo is a per-open-session cache and is rebuilt on the next open |
| Layouts & accessibility | phone (one-pane) · tablet (two-pane) · light/dark unchanged; TalkBack keeps `Cell output`, `Cell image output`, `N lines hidden` and `Show more outputs`; every control keeps its 48dp target |
| Paired follow-up (only if intentionally narrower than the whole workflow) | `—` |

## Demo

Run on **the arm64 tablet** (`SM-X216B`): the fixture runs a cell, and on x86_64 `MainActivity` falls
back to `FakeKernelGateway` and echoes the source back.

1. Build and install the debug APK (`./gradlew :app:assembleDebug`, `adb install -r`). Import
   `.maestro/fixtures/footprint-notebook.ipynb` through the app's own import door — a release APK is
   not debuggable, so `run-as` cannot seed a release install, and the driver below imports it once
   and reopens the copy afterwards.
2. Open it. Record `dumpsys meminfo com.jupydroid.app` (PSS) and the process's CPU from two
   `/proc/<pid>/stat` readings.
3. Scroll the whole document (8 swipes). Record PSS, `dumpsys gfxinfo` frame stats and CPU over the
   scroll.
4. Type ten characters into the image cell and ten into the text cell, and record the CPU each
   keystroke costs.
5. Run the `print("footprint run")` cell; record the run's CPU.
6. Idle ten seconds and record the idle CPU.
7. Kill and relaunch — the notebook draws the same and the readings are of the same order.
8. Take a screenshot at every step and at the end of each scroll, and read them: the frame must show
   the same document as before the change.

The numbers to beat are the audit's readings on this fixture (`docs/research/parity-ledger.md`
§T5/J2): open `104,806 kB` PSS / `2,620 ms` CPU; scroll `125,038 kB` PSS / `3,390 ms` CPU (69.5 % of
a core); a keystroke `270 ms` in the image cell and `310 ms` in the text cell; one run `760 ms`;
idle `10 ms`.

Reproduce the readings with `scripts/footprint-notebook-driver.sh <label> 3`, then
`scripts/read_gfxinfo.py <state>/gfxinfo.txt`, `scripts/read_app_cpu.py <state>` and
`scripts/footprint_notebook_report.py <driver-output>`. The driver is a measurement, not a gate; the
pass/fail flow for the drawing itself is the Maestro flow below.

The item is not `shipped` until this has been run on that device, with screenshots, UI dumps and
`maestro.log` captured locally (never committed, [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md))
and every step's observed result recorded in the commit body.

## Who else implements this

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | FULL | `packages/notebook/src/widget.ts` (`windowingMode`, `renderCellOutputs`, `_runOnIdleTime`), `packages/notebook/src/windowing.ts` (`NotebookWindowedLayout`), `packages/ui-components` (`WindowedList`, `WindowedLayout`) | A windowed list plus a per-cell mode: `contentVisibility` keeps every cell in the DOM with `content-visibility: auto` and `contain-intrinsic-size`, `defer` renders cells in idle-time batches, and an off-screen cell is a placeholder until it is reached |
| `vscode` | FULL | `src/vs/workbench/contrib/notebook/browser/view/notebookCellList.ts` (`NotebookCellList extends WorkbenchList`), `.../view/renderers/backLayerWebView.ts` (`_createInset`, `removeInsets`) | `WorkbenchList` virtualizes cells with an `IListRenderer` per kind; the output layer creates an inset only for a rendered cell and removes it when the cell is disposed |
| `vscode-jupyter` | ABSENT | `src/notebooks/outputs/` (mime tracker, traceback formatter) | Controller and kernel side; it registers no renderer and owns no list — rendering is VS Code's |
| `intellij-community` | ABSENT | `jupyter/src` (file type, PSI), `notebooks/notebook-ui/src` (marker renderers, editor appearance) | Community carries the Jupyter PSI and visualization helpers; the cell list and output panels are not in this repository |
| `termux-app` | ABSENT | — | A terminal emulator; no notebook |
| `winlator` | ABSENT | — | A container front-end; no notebook |
| the shipped rootfs | ABSENT | — | `jupyter_server` produces outputs and never renders them |

**Count:** 2 of 7 implement this. The two that do are the two this app has always measured itself
against, and both reach it with a windowed list — the mechanism `EditorContent` already uses — plus,
in JupyterLab's case, a decision about *what* an off-screen cell keeps.

## Implementation inventory

### jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12

| Concern | Files |
|---|---|
| Domain model | `packages/notebook/src/widget.ts` (`INotebookConfig.windowingMode`), `packages/cells/src/model.ts` |
| Port / protocol | none — a Lumino layout decision |
| Adapter | `packages/notebook/src/windowing.ts` (`NotebookWindowedLayout extends WindowedLayout`), `packages/ui-components/src/components/windowedlist.ts` |
| UI entry point | `packages/notebook/src/widget.ts` (`onUpdateRequest` → `_runOnIdleTime`, `renderCellOutputs`) |
| Persisted state | none: `windowingMode` is a setting, not a document attribute |
| Empty / error / loading states | `packages/cells/src/placeholder.ts` (`getOutputPlaceholderText`) — a placeholder keeps the cell's own height estimate |
| Accessibility specifics | none specific; the placeholder is `aria-hidden` text |
| Edge cases it handles | a placeholder is forced to render before search reads outputs (`renderCellOutputs`, `:474-486`); estimated heights are written back (`setEstimatedWidgetSize`) |

### vscode@3f3380c668d07649b953eb8278354b2f263ea6ff

| Concern | Files |
|---|---|
| Domain model | `src/vs/workbench/contrib/notebook/browser/notebookBrowser.ts` (`CellViewModel`), `.../viewModel/` |
| Port / protocol | `src/vs/base/browser/ui/list/list.ts` (`IListRenderer`, `IListVirtualDelegate`) |
| Adapter | `src/vs/workbench/contrib/notebook/browser/view/notebookCellList.ts`, `.../view/notebookCellListView.ts` |
| UI entry point | `.../view/cellPart.ts` (per-kind renderer), `.../view/renderers/backLayerWebView.ts` (output insets in the webview) |
| Persisted state | none: list state is view state |
| Empty / error / loading states | `.../view/renderers/backLayerWebView.ts` (`initialize`, `removeInsets`) — an inset exists only while its cell is rendered |
| Accessibility specifics | the list's own `aria` roles; cell parts carry their own `aria-label`s |
| Edge cases it handles | a cell taller than the viewport is one list item, so its outputs are all insets; output virtualization is *not* per output |

**Where the two disagree:** JupyterLab keeps an off-screen cell in the DOM and skips its layout and
paint (`content-visibility`), while VS Code removes it and rebuilds on scroll (the virtual list). Both
end at the same cost profile; they differ in what survives a scroll-away. That disagreement is the
decision this item has to make for Compose, which has no `content-visibility`: `LazyColumn` disposes,
so the second shape is the one available — which is what `EditorContent` already is.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| The cell window | jupyterlab → `contentVisibility` keeps nodes, `defer` batches on idle; vscode → virtual list | Keeping nodes preserves scroll position and widget state; a virtual list uses less memory | Keep the `LazyColumn`: it is the virtual list, it already keys cells by id with a `contentType`, and the audit's off-screen cost is the *render walk*, not composition — to be proved by T4's test before any new mechanism |
| One render per output | jupyterlab/vscode → one widget per output, created once with the model | A widget is identity; Compose has none | A content-keyed memo (`OutputRenders`) owned per notebook, so the drawing, the headings and search share one `render()` result |
| Where the memo lives | — (no reference has this problem) | Composition `remember` is native but unreachable from reducers; the ViewModel is reachable but adds a parameter to state derivations | Decide in T1 on evidence: which dispatchers call the reducers |
| Decoded images | browsers cache decoded images per URL; VS Code's webview does the same | Bitmaps are large; caching them raises PSS to avoid decode cost | T3: only if the post-T1 scroll numbers still show the decode |
| Outputs below a tall cell's fold | vscode does not virtualize outputs; jupyterlab's `contentVisibility` applies to the cell | Per-output windowing would need a nested scroller, which Compose does not support in one axis | Not built unless T3's measurement names it; the existing 50-output cap and line windows are the bound |

Anything here that outlives the item becomes an ADR before the PRD is deleted.

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A windowed cell list | `app/src/main/java/com/jupydroid/app/ui/editor/EditorContent.kt` (`LazyColumn`, keyed, `contentType`) | `jupyterlab@7f0e690 packages/notebook/src/windowing.ts`; `vscode@3f3380c6 .../view/notebookCellList.ts` | **Present** — the gap text's "the whole document is composed" is not what the code does; T4 records the measurement |
| One render per output | `CellOutputsView.kt` renders the list and the drawn prefix again; `CellHeadings.kt` renders for the table of contents; `SearchHit.kt` renders for search | one widget per output in both references | **Absent** — four renders of the same output on one frame, and a full walk per keystroke |
| The headings read what is drawn | `EditorScreen.kt` calls `tableOfContentsHeadings` in the screen body | `packages/cells/src/widget.ts` `getHeadings` reads the cell's own outputs | **Absent** — the walk decodes every image on every state emission |
| Off-screen outputs below a fold | composed for a cell in view; bounded by the 50-output cap and line windows | vscode also composes a tall cell's outputs | **Present** (same bound as VS Code) |
| Search over outputs | `SearchHit.kt` renders outputs when output search is on | `searchprovider.ts` reads the rendered DOM | **Present and partial** — it re-renders rather than reading the drawing's render |

Ours is: windowing **complete** at cell granularity, render-once **absent**, heading derivation
**absent** as a shared render.

## Deviations

- **No `content-visibility` shape.** Compose has no equivalent; the `LazyColumn` disposes an
  off-screen item, which is VS Code's shape. Scroll position is preserved by the list's own state,
  not by keeping nodes.
- **No idle-batch rendering (`defer`).** The list composes the viewport in the frame it is laid out,
  which is the same guarantee the reference's `defer` gives up batching to reach.
- **The table of contents is not a second renderer.** It reads the same `RenderedOutput`s, which
  narrows it to the mime types this app draws — already true before this item.

## Open decisions

1. ~~**Which thread calls the reducers that render.**~~ Settled by T1: the memo is not owned by a
   composition, because search's reducer cannot reach one, so a monitor confines it - the mechanism
   its invariant needs ([ADR-0185](../adr/0185-a-shared-mutable-site-is-confined-by-the-mechanism-its-invariant-needs.md)).
2. ~~**Whether an off-screen cell is composed at all today.**~~ Settled by T4: it is not - 6 of 30
   frames - and the one exception is the focused head, which Compose pins so the keyboard's owner
   outlives the scroll. `GAP-221`'s text follows the measurement rather than the gap's wording.
3. ~~**What a keystroke actually spends.**~~ Settled by T2: two frames per keystroke, and the cost
   is the frame's own — recomposition of the field's scopes, the visible window's draw recording,
   and RenderThread/GPU — not the document walk. The audit's 270/310 ms does not survive a marginal
   measurement (`10` against `20` keystrokes gives `42`/`46` ms); `GAP-220` carries the breakdown.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — (no model change) |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `ui/editor/OutputRenders.kt` (new), `CellOutputsView.kt`, `EditorCell.kt`, `EditorContent.kt`, `EditorScreen.kt`, `CellHeadings.kt`, `SearchHit.kt`, `CellSearchHighlight.kt` |
| `di/AppContainer` | — |
| unit tests | `app/src/test/.../ui/editor/OutputRendersTest.kt`, `CellHeadingsTest.kt`, `SearchHitTest.kt`, `RenderedOutputTest.kt` |
| instrumented tests | `app/src/androidTest/.../ui/editor/CellOutputsViewTest.kt` (render count), `.../EditorCellsWindowTest.kt` (a cell past the viewport is not composed) |
| `.maestro/` flow + `scripts/` driver | `.maestro/notebook-draws-what-is-on-screen.yaml`, `scripts/notebook-draws-driver.sh`; the numbers come from `scripts/footprint-notebook-driver.sh` |

## Tasks

- [x] T1 — **Each output renders once, and every caller reads that render.** `OutputRenders` holds one
  answer per output content (weakly keyed, monitor-confined), `CellOutput.render()` reads it, and
  `CellOutputs` draws its prefix as a slice of the one pass rather than a second one. Red first: the
  same output renders to the same instance (`RenderedOutputTest`), and the memo's own counts
  (`OutputRendersTest`) - both red against the uncached `render()`.
- [x] T2 — **Find what a keystroke actually spends.** The A/B on the audit's fixture (debug build,
  one cycle each side) moved nothing: open `14,030 -> 14,190 ms`, edit-image `410 -> 390 ms`,
  edit-text `430 -> 430 ms`, scroll `4,020 -> 4,980 ms`, PSS `183.6 -> 183.8 MB`. So the 270/310 ms
  keystroke the audit attributed to the render walk is spent elsewhere. T2 profiles the keystroke
  (`simpleperf` on the edit, or the frame's own trace) and names the cost before anything else is
  changed; `GAP-220`'s attribution is corrected in the same commit. **Done:** ten against twenty
  keystrokes (3 cycles each, medians) give `42 ms` in the image cell and `46 ms` in the text cell,
  linear from zero, so the audit's figure is not a steady-state per-keystroke cost. The profile
  names two frames per keystroke: recomposition ≈4 ms and draw-command recording ≈3 ms a frame,
  RenderThread drawing ≈5 ms, key dispatch ≈4 ms an event, and measure/layout 0.07 ms. What remains
  is the window's draw, not a document walk; `GAP-220`'s prose carries the numbers.
- [x] T3 — **Measure what is left of the scroll.** Re-run the footprint driver after T2's repair;
  if a decoded image still dominates, cache it by content with a byte bound, red-first on a decode
  count; if not, record the reading and build nothing. **Done, and nothing was built:** three
  cycles on `SM-X216B` put the scroll at `4,980 ms` of CPU at `102.6 %` of a core (`PSS 204,441 kB`,
  329 frames, 9.12 % janky, p99 85 ms; the audit read `3,390 ms`/`69.5 %`, and T1's single cycle
  read `4,980 ms`/`94.6 %`, so the heavier scroll is not T1's doing). A `simpleperf` sample of the
  app across the same eight swipes (`FOOTPRINT_PROFILE_SCROLL=1`, 5,306 samples over 8 s) holds
  **no decode of any kind at 0.5 %**: no base64, `BitmapFactory`, `SkPngCodec` or `nativeDecode`
  symbol, so the whole decode path is ≤26 samples ≈ ≤21 ms of the scroll, against a 10 %/250 ms
  bar. What it does hold is the frame - `SkiaOpenGLPipeline.draw` 11.3 %, `EditorContent`
  11.1 %, `EditorCell` 10.6 %, `CellFrame` 8.9 % inclusive, the HTML table's measure 5.6 %, the
  image's own draw 1.8 % - and the ART interpreter (~31 % self), the debug build running Compose
  without AOT. A content cache would save at most that ≤21 ms, so none was added; what remains is
  the window itself (T4).
- [x] T4 — **Record the window.** An instrumented test that a cell past the viewport composes
  nothing, plus the scroll PSS/CPU reading; `GAP-221` closes on what it shows. **Done:** 30
  one-line cells hold 6 frames on `SM-X216B` (`EditorCellsWindowTest`), and scrolling to the last
  cell disposes every cell between it and the viewport; the one exception is the head, which
  `Modifier.focusable` pins through `PinnableContainer` until the head moves - one cell, and what
  keeps command mode's keys alive after a touch scroll. The scroll reads `4,980 ms` at `102.6 %` of
  a core, `PSS 204,441 kB`, 329 frames, 9.12 % janky (T3's three untraced cycles, same code state),
  and `GAP-221`'s text carries both.
- [ ] T5 — **The device demo and the close-out.** The Maestro flow, the before/after table, the ADR
  for the memo's ownership, the gap and backlog rows, and this PRD's deletion.

Each is one commit.

## Out of scope

- The per-tab memory, binders and shells a closed tab keeps (`JD-116`, `GAP-222`).
- Streaming-output batching and the kernel comms path (`NotebookCellRuns`, `KernelEvent`).
- Markdown and HTML parsing performance (`markdown/`, `html/`); this item only stops it repeating.
- The terminal, chat and debugger surfaces.
