# JD-152 — A code cell's frame wraps its line numbers with wrapping off, and each number sits on its line

Milestone: `M13.5` · State: shipped · Depends on: — · Closes: —

## Outcome

A developer reading a code cell with **Wrap code lines** off sees the cell's rounded frame drawn
around its line-number gutter - all four corners and all four borders - and each number standing on
the same baseline as the line it numbers.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | unchanged |
| Empty (with actionable CTA) | unchanged - an empty cell draws one number and the same frame |
| Error (cause + recovery / retry) | unchanged |
| Success | the frame encloses gutter and code; each number's ink shares its line's baseline, in both wrap modes |
| Persisted after kill & relaunch | unchanged - `Wrap code lines` is `files/editor-settings.json` and decides which branch draws |
| Layouts & accessibility | phone one-pane and tablet two-pane, both wrap modes; the numbers stay out of the accessibility tree (they are drawn on a canvas) |
| Paired follow-up (only if intentionally narrower than the whole workflow) | — |

## Demo

On `SM-X216B`, with **Wrap code lines off** (Space Settings), open a notebook with a code cell.

1. The cell's frame is a rounded rectangle whose border runs above the gutter and down the gutter's
   left side, with both left corners rounded.
2. The number `1` stands on the same baseline as the code on its line.
3. Turn **Wrap code lines** back on: the same two readings hold, and a long line wraps.
4. Frames and a UI dump at each step, local under the evidence tree (never committed,
   [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

Measured on the tablet at the commit this item starts from, 1280dp landscape, 240dpi (1.5 px/dp):

| Reading | Wrap on (correct) | Wrap off (the defect) |
|---|---|---|
| Left border colour at mid-height, x = 0 | `(44, 45, 46)` - the border | `(25, 26, 27)` - the cell background, painted over it |
| Top border's leftmost pixel | x = 810, on the corner arc from the frame's 797 | x = 871 - 49dp of border missing, exactly the gutter's column |
| Number ink against its line's code ink | +1 px | −11 px (−7.3dp), the editor box's own inner padding |

## Who else implements this

Only the rule this repair restores was read for the item; the other rows are honest absences of
reading, not claims of absence.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | FULL | `jupyterlab@7f0e690680a7 packages/cells/style/inputarea.css:18-26` | the bordered `.jp-InputArea-editor` is the editor panel, and CodeMirror draws its gutter *inside* it, so the frame encloses the numbers |
| `vscode` | not read for this item | — | — |
| `vscode-jupyter` | not read for this item | — | — |
| `intellij-community` | not read for this item | — | — |
| `termux-app` | not read for this item | — | — |
| `winlator` | not read for this item | — | — |
| the shipped rootfs | not read for this item | — | — |

**Count:** 1 of 7 read for this item - the border rule is the one our own `CellEditorBox` already
took from this reference, and nothing here takes a new decision.

## Implementation inventory

### ours, at the commit this item starts from

| Concern | Files |
|---|---|
| The frame, its corner and its inner padding | `app/src/main/java/com/jupydroid/app/ui/editor/CellEditorBox.kt` (`cellEditorBox`) |
| Where the two children are placed | `app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt` (`CodeCellArea`, and the `modifier` the caller passes) |
| The gutter drawn in the field's own chain (wrap on) | `app/src/main/java/com/jupydroid/app/ui/editor/LineNumbers.kt` (`Modifier.lineNumbers`) |
| The gutter drawn as a sibling (wrap off) | `app/src/main/java/com/jupydroid/app/ui/editor/GutterOverlay.kt` |
| The one number each line gets | `app/src/main/java/com/jupydroid/app/ui/editor/LineNumbers.kt` (`rememberGutterMetrics`) |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the gutter gets the text's origin | (a) the frame moves to the area that holds both children · (b) the overlay is offset by the box's inner padding · (c) the wrap-off branch draws the gutter in the field's chain like the wrapped one | (b) repeats `Spacing.sm` in a second place and still leaves the overlay painting outside the frame; (c) is the one thing the overlay exists to avoid - `horizontalScroll` translates every draw call in its own chain, so a gutter chained there scrolls away with the code | (a) - `CodeCellArea`'s `Box` takes the caller's `cellEditorBox`, so the border encloses the gutter and both children start inside the same padding |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| the frame encloses the gutter | `CodeCellField.kt` placed the gutter as a sibling of the bordered field | `jupyterlab@7f0e690680a7 packages/cells/style/inputarea.css:18-26` | **present but wrong** in the wrap-off branch since the branch shipped - not the regression the report inferred: the sibling shape is unchanged at `8a16b1dfc` (2026-09-15) and the two refactors that later touched the file (`3edbf8e82`, `5f8de42fe`) only moved and named the same three lines |
| numbers share their line's baseline | same cause: the overlay draws at the box's origin, the text one inner padding below it | — | **present but wrong**, same branch |

## Deviations

None.

## Open decisions

None.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt` |
| `di/AppContainer` | — |
| unit tests | the existing JVM `LineNumbersTest` (line starts, width) - unchanged |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/ui/editor/CellGutterFrameTest.kt` - the frame's edge and the baseline are pixels, which no JVM test can read |
| `.maestro/` flow + `scripts/` driver | `.maestro/cell-frame-wraps-its-numbers.yaml`, `scripts/cell-frame-wraps-its-numbers-driver.sh` |

## Tasks

- [ ] T1 red: `CellGutterFrameTest` - the frame's left edge is the border colour with wrapping off, and a
      number's ink sits on its line's ink.
- [ ] T2 the frame moves to the area holding both children, `CellGutterFrameTest` green and
      `CellEditorBoxTest` unchanged.
- [ ] T3 the flow and driver, run on the tablet in both wrap modes.

## Out of scope

The markdown and raw fields' gutter: they draw it in their own field chain (`Modifier.lineNumbers`)
with no sibling overlay, so their frame and baselines are already right. The wrapped branch of the
code field, for the same reason - measured correct before this item started.
