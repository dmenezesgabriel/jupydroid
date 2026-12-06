# ADR-0197 — A notebook draws its viewport and renders each output once

Status: accepted
Date: 2026-12-06

## Context

The notebook's list was already windowed, and the audit's prose said it was not: `EditorContent`
draws `LazyColumn(itemsIndexed(onScreen))` keyed by cell id, and a 30-one-line-cell test finds **6 of
30** cells composed on `SM-X216B`, with every cell between the viewport and the end disposed when the
scroll reaches the end (`EditorCellsWindowTest`). What was not bounded was the work around the
window: four call sites rendered the same output in one frame - the list (`CellOutputsView`), the
drawn prefix under the 50-output cap, the table of contents (`CellHeadings`), and search
(`SearchHit`) - and the headings walk ran in `EditorScreen`'s body, so it repeated on every state
emission, every keystroke included. A 262 KB base64 image was decoded and discarded dozens of times
a second.

Compose has no `content-visibility`. The reference split is therefore decided for us: JupyterLab
keeps every off-screen cell in the DOM and skips its layout and paint
(`jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12 packages/notebook/src/windowing.ts`), VS Code's `WorkbenchList` removes the
cell and rebuilds it on scroll (`vscode@3f3380c668d07649b953eb8278354b2f263ea6ff .../view/notebookCellList.ts`). A `LazyColumn`
disposes, so this app is VS Code's shape.

## Decision drivers

- Cost follows the viewport, not the document.
- One answer per output, shared by every caller that draws or reads it.
- The memo must be reachable from a reducer that searches outputs, not only from a composition.
- Nothing is built without a measurement that names it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `content-visibility`-style node retention | Keeps widget state and scroll anchoring | No Compose equivalent; the list already disposes |
| The keyed `LazyColumn` as the window | Native, already present, typed by cell kind | A disposed cell rebuilds on scroll back; scroll position is the list's own state |
| The memo in a composition (`remember`) | Free lifetime | Search's reducer cannot reach a composition, so its path would render again |
| A process-wide, content-keyed, weakly held memo | Every caller shares one render; a dropped output takes its render with it | A render can be recomputed if the output is recreated, and the map needs confinement |
| A decoded-image cache | Saves the decode | The scroll's profile holds no decode at 0.5 % - at most 26 samples, about 21 ms of 4,980 ms |
| Per-output virtualization inside a cell | Bounds a tall cell's outputs | Needs a nested scroller in one axis, which Compose does not support; the 50-output cap and line windows already bound it, as they do in VS Code |

## Decision

`EditorContent`'s keyed `LazyColumn` is the window: a cell past the fold is not composed, and
nothing keeps the document's nodes alive. The one exception is Compose's own: `Modifier.focusable`
pins a focused item through `PinnableContainer`, so the head frame owns command mode's keyboard
focus until the head moves - one cell, and what keeps the keys aimed at something after a touch
scroll.

`CellOutput.render()` reads one memo per output content (`OutputRenders` in
`app/src/main/java/com/jupydroid/app/ui/editor/RenderedOutput.kt`). The memo is a `WeakHashMap`
keyed by the output, so an output the notebook drops takes its render with it and a stream's
growing chunks are collected as they are replaced; two equal outputs share one render. It is
confined by its own monitor, because the kernel's collectors can ask from `Dispatchers.IO` while
the screen asks on main - the mechanism its invariant needs, per
[ADR-0185](0185-a-shared-mutable-site-is-confined-by-the-mechanism-its-invariant-needs.md). A null
render is remembered as one. The list, the capped prefix, the table of contents and search all read
the same answer.

No decoded-image cache and no per-output windowing were added: the scroll's `simpleperf` sample has
no decode at 0.5 %, and the 50-output cap and line windows bound a cell's outputs as VS Code does.

## Consequences

- A keystroke costs its frame, not a document walk: ten against twenty keystrokes give **42 ms** in
  the image cell and **46 ms** in the text cell, linear from zero, and the profile names two frames
  per keystroke - recomposition, draw-command recording, RenderThread drawing and key dispatch.
  The audit's 270/310 ms is not a steady-state per-keystroke cost.
- The scroll reads **4,980 ms** of CPU at **102.6 %** of a core (`PSS 204,441 kB`, 329 frames,
  9.12 % janky, p99 85 ms over three untraced cycles), with `SkiaOpenGLPipeline.draw` (11.3 %),
  `EditorContent` (11.1 %) and `EditorCell` (10.6 %) carrying it and the whole decode path at most
  21 ms. What remains is the frame, so no further windowing mechanism is warranted.
- Memory follows the live outputs: a cell scrolled away releases its render with its nodes, and the
  memo cannot pin a document nobody holds.
- A later reader will be tempted to remove `Modifier.focusable` from the head to release it on a
  scroll-away. That drops command mode's keyboard owner after a touch scroll; the pin is Compose's
  own mechanism for keeping it, not an accident.
- A new caller that draws or reads an output goes through `render()`; deriving its own would put a
  fifth render back on the frame, and the count is what the `OutputRendersTest` and
  `RenderedOutputTest` pin.
