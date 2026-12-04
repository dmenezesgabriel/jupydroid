# JD-125 — The signature card is drawn where its caret is

Milestone: `M13` · State: in-progress · Depends on: — · Closes: `GAP-232`

## Outcome

Typing `(` — or `,`, or `=` — inside a call in a running notebook draws the signature card again,
its edge on the caret's own line, on `SM-X216B` and on `dev36`.

## Demo

A numbered script run from a cold start, on **`SM-X216B`**: the flow types into a cell and runs one,
and on x86_64 `MainActivity` falls back to `FakeKernelGateway`, so an emulator cannot answer through
the real `pylsp` ([ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. `scripts/signature-help-driver.sh` — seeds `Signature Help.ipynb`, opens the `base` Space, runs
   the warmup cell on the real kernel, types `import os`, `Enter`, then `os.path.join(`:
   `Signature help` appears and the frame shows jedi's `join(path: LiteralString, /, *paths:
   LiteralString) -> LiteralString` over the caret line (frames `01`–`04`).
2. The same flow's second half: `a,` re-asks inside the call, `)` clears the card, and the cell's
   source reads back with every character the card floated over.
3. `am instrument` for `SignatureHelpPopupTest` on the tablet **and** on `dev36`:
   `adb shell am instrument -w -e class com.jupydroid.app.ui.editor.SignatureHelpPopupTest
   com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner`.
4. Kill and relaunch — the card appears again for a typed `(`.

Screenshots, dumps, `maestro.log` and `logcat` stay local and are never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)); the commit body
carries the readings and what each frame showed.

## Who else implements this

**This is a defect in a port that already exists, so nothing new is taken from a reference.** The
trigger semantics and the ABOVE-first placement are VS Code's, already adopted and cited in
`CellSignatureHelp.kt` (`parameterHintsModel.onTypeHint`/`isTriggered`, `parameterHintsWidget.ts:177`);
[`../research/parity-ledger.md`](../research/parity-ledger.md)'s LSP table records the operation as
present, triggered on the probe's own `(`, `,`, `=`, and
[`../architecture.md`](../architecture.md)'s `GAP-232` row records the absence this item repairs.

`reference/` is not in this clone, so the rows below distinguish what the repository has already
recorded from what this session re-read. **Only VS Code answers for this item** — it is authoritative
for presentation ([`../architecture/cross-cutting.md`](../architecture/cross-cutting.md) §8.3), and
both defects are in our rendering of its model, not in a behaviour we have still to port.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `vscode` | FULL | `src/vs/editor/contrib/parameterHints/` — the model and the widget, as `CellSignatureHelp.kt` cites them | `onTypeHint` arms on a typed trigger, `isTriggered` keeps re-asking, the widget prefers ABOVE the caret |
| `jupyterlab` | not re-read this session | — | Our signature help is the LSP port, not Jupyter's completer; nothing to adopt |
| `vscode-jupyter` | not re-read this session | — | Kernel selection, not this surface |
| `intellij-community` | not re-read this session | — | Its parameter-info popup is its own editor's; nothing to adopt |
| `termux-app` | absent by design | — | A terminal, no editor |
| `winlator` | absent by design | — | Container lifecycle, no editor |
| the shipped rootfs | PARTIAL | `pylsp`'s `signatureHelp` and its `triggerCharacters`, measured by `LspSurfaceProbeTest` | Answers the ask; our half is what draws it |

**Count:** one of seven answers for this item; four say nothing either way and two have no editor at
all. That is the expected shape for a repair of our own port, and it is why no adoption decision
below is a port decision.

## Implementation inventory

The files an implementer must open. No reference has an inventory row: the port is already ours.

| Concern | Files |
|---|---|
| The state holder the regression lives in | `app/src/main/java/com/jupydroid/app/ui/editor/CellSignatureHelp.kt` — `SignatureHelpAnswering.handle`/`clear`, `rememberCellSignatureHelp` |
| The trigger rule (correct, unit-tested) | `app/src/main/java/com/jupydroid/app/ui/editor/SignatureHelpQuery.kt` |
| The card and its anchor | `CellSignatureHelp.kt` (`SignatureHelpPopup`, `SignatureCard`), `CodeCellField.kt` (`CellPopups`, `caretRect`), `CompletionPopupPosition.kt` (`preferAbove = true`) |
| The anchor decision this must not undo | [`../adr/0158-a-cells-popups-emit-inside-the-fields-decorator.md`](../adr/0158-a-cells-popups-emit-inside-the-fields-decorator.md) |
| JVM tests | `app/src/test/java/com/jupydroid/app/ui/editor/CellSignatureHelpTest.kt`, `SignatureHelpQueryTest.kt`, `CompletionPopupPositionTest.kt` |
| Instrumented test | `app/src/androidTest/java/com/jupydroid/app/ui/editor/SignatureHelpPopupTest.kt`, `PopupAnchorAsserts.kt`, `BoxedFieldModifier.kt` |
| The live demo | `.maestro/signature-help.yaml`, `scripts/signature-help-driver.sh`, `.maestro/fixtures/signature-help.ipynb` |

Two defects, one file apart:

1. **No typed trigger fires.** The flattening in `8c973592d` routed both "the field lost focus" and
   "this frame asks nothing" through one `clear()`, and `clear()` sets `previous = null`. The next
   frame therefore has no text to diff, so `typedCharBetween` is never called and no keystroke is
   ever a trigger.
2. **The card's edge misses the caret's line at the tablet's density.** `b6418fb05` measured 9/9 on
   `dev36` at density 1.0; the same class times out at the edge read on `SM-X216B` at both font
   scales. The gap is not yet known, because the poll throws before the assertion that prints it.

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the fault is fixed | repair the popup / relax the test / restore the state machine | A popup or test repair leaves every typed trigger dead and hides the evidence | The state machine: the first wrong decision is the discarded `previous`, and a symptom fix is what `principle-fix-root-causes` forbids |
| One `clear()` or two transitions | keep the merged helper / name focus loss apart | The merged helper is one line shorter and erases the diff text | `forget()` for focus loss, `clear()` for the card: the invariant "previous is the last frame seen while focused" becomes explicit |
| The JVM regression | instrumented class only / expose the holder `internal` | A widened visibility for a test | The JVM test: the ask the server receives is observable behaviour, and it fails in 120 ms where the device needs a tablet |
| The edge read | 1px tolerance / a relationship in dp | A px tolerance is density-bound: it passes at 1.0 and can fail at 1.5 for a sub-dp gap | Decided from the measured gap, not now; the assertion must express the rule ("the card's edge rests on the caret's line"), never a padding |
| The edge reproduction | tablet only / dev36 at the tablet's size and density | An emulator is not the tablet | `dev36` at `1200x1920`/`density 240` diagnoses and pre-verifies; the tablet is the proof the item closes on |

## Gap analysis — what we already have

| Concern | Ours today | Best reference | Gap |
|---|---|---|---|
| Trigger semantics | `SignatureHelpQuery.kt`, green unit tests | `vscode` `parameterHintsModel` | complete |
| The state holder that feeds it | `SignatureHelpAnswering` | `vscode` `parameterHintsModel` | **present but wrong** — the text the next frame diffs is discarded (`defect 1`) |
| The card | `SignatureHelpPopup`, `SignatureCard` | `vscode` `parameterHintsWidget` | present; edge off at the tablet's density (`defect 2`) |
| The anchor | popups emit inside the field's decorator | — | complete ([ADR-0158](../adr/0158-a-cells-popups-emit-inside-the-fields-decorator.md)) |
| The live proof | `.maestro/signature-help.yaml` + driver | — | present; the recent reading used ad-hoc flows instead (one frame holds `hos.path.join()`, another an empty cell) — the driver is the flow this item proves with |

## Deviations

None from a reference. The repair stays inside the port, and nothing here ports new behaviour.

## Open decisions

- **The edge's cause** — measured before it is decided: instrument the read so the failure prints
  `popup.top`, `inner.bottom`, the gap and the anchor, then choose between the production
  conversion (a float rect truncated to `IntRect`) and the assertion's own expression of the rule.
- **The device for the edge's diagnosis** — `dev36` at the tablet's size and density, because the
  tablet was detached when this item started; the class still has to be green on the tablet before
  the row says shipped.

## Surface

| Layer | Files |
|---|---|
| `ui/editor` | `CellSignatureHelp.kt` (the state holder; possibly `caretRect` in `CodeCellField.kt`) |
| unit tests | `app/src/test/java/com/jupydroid/app/ui/editor/SignatureHelpAnsweringTest.kt` (new) |
| instrumented tests | `SignatureHelpPopupTest.kt` (the edge read says what it measured) |
| docs | `docs/backlog.md` row, this PRD deleted when the item ships |
| device | `SM-X216B` for the demo and the class; `dev36` for the class |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] T1 — This PRD, and the bisect that names the commit where the card stops being displayed:
  `029ae7b98` (`8c973592d^`), `8c973592d`, `c92720dff` (`5f8de42fe^`), `5f8de42fe`, built in one
  worktree on one `dev36` session and run with `am instrument -e class …SignatureHelpPopupTest`.
  The result goes in the commit body, never here.
- [x] T2 — The state holder keeps the frame's text: a JVM test on the ask the server receives
  (no ask after a non-trigger frame, one ask on the typed `(`, one more while armed, none after a
  focus loss and a refocus), then `forget()`/`clear()`; the class on `dev36` green.
- [x] T3 — The card's edge on its caret's line at the tablet's density: the instrumented read
  prints the numbers, the cause is fixed red-first, and the class is green on `dev36` at the
  tablet's size and density.
- [ ] T4 — The demo on the tablet through `scripts/signature-help-driver.sh`, the class green on
  both devices, the backlog row rewritten as the shipped capability, this PRD deleted, and the
  commit that ships it ends with `Order-Done: 5`.

## Out of scope

- `JD-111`'s remaining tasks (T10–T17); the editor's control flow stays as `JD-111` left it.
- The popup anchor ([ADR-0158](../adr/0158-a-cells-popups-emit-inside-the-fields-decorator.md)) and the
  completion and hover cards: they are green on both devices and unchanged here.
- New signature-help features — the surface is the LSP's, already ported.
