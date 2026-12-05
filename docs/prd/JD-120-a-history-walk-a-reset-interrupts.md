# JD-120 — A history walk a reset interrupts writes nothing into the cell

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

## Outcome

After a cell change or a keystroke ends a history walk, nothing the walk asked the kernel for lands in
the cell, and the next tap starts a walk over a tail fetched for the cell that has the caret.

## Why this was reopened

The row shipped after `22e128ad1` put the cursor, the tail and the batch under the collaborator's
monitor and added the generation check. `.autopilot-run/reviews/c3c640a7.md` reproduced two gaps:

1. `NotebookHistory.commit` still calls `into(entry)` **after** leaving the monitor
   (`NotebookHistory.kt:190-195`). `reset()` runs on the screen's thread (`EditorViewModel.kt:451`)
   while the walk runs on `kernelScope`, and `FocusedCellInput.replaceAll` reads whichever field is
   attached when it is called (`FocusedCellInput.kt:118`). A reset that lands between the generation
   check and the write therefore still writes the old walk's entry into the newly focused cell -
   exactly what the item's own chosen mechanism said could not happen.
2. The demo's step 6 was never driven. `.maestro/access-kernel-history-across-cells.yaml` has one
   `launchApp` and ends at frame `06`; nothing force-stops and relaunches, so neither "the notebook
   is on disk as the flow left it" nor "the walk still starts fresh per cell" was shown.

## Demo

On `SM-X216B` (the walk asks a real kernel what it ran; the emulator's `FakeKernelGateway` answers
from the app's own process). A two-cell notebook, driven by `.maestro/`:

1. Cold start: install, launch, open the Space, open `History Across Cells.ipynb`, **Run all cells**.
2. Delete the two oldest cells, so the text the walk recalls is on no screen - the flow's own premise
   that what comes back came from the kernel.
3. Tap `draft = 0`, tap **Previous kernel history entry** twice: the field reaches `alpha + 1`, a
   deleted cell's source.
4. Tap `switch = 5` - a cell change, which ends the walk. The field must no longer hold `switch = 5`.
5. Tap **Previous kernel history entry** once: the field holds `draft = 0`, the newest entry the fresh
   walk reached; a walk that survived the cell change would step on to the deleted `alpha = 41`.
6. `stopApp`, `launchApp`, reopen the notebook: it holds `alpha + 1` and `draft = 0` - the two cells
   as the walk left them - and the deleted `alpha = 41` and `switch = 5` are on no screen. Run all
   cells (which opens the session a walk needs after a relaunch), tap `draft = 0`, tap **Previous
   kernel history entry**: the field holds `switch = 5`, the newest entry of the fresh kernel history
   other than the cell's own text, not a cursor inherited from the first sitting.

The 150 ms debounce and a local websocket make the interrupt window too short to hit by hand, so step
4's *reset path* is what the device shows; the race itself is closed by the unit test below, which is
what this item's row names as its verification.
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md) — the captures are
local, the commit body quotes what they showed.)

## Who else implements this

The question is not "does a reference have history recall" but **"who guards the walk's cursor and tail
when the fetch and the edit run on two threads"**. Only one reference has the walk at all, and it does
not need the guard:

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` `7f0e690` | FULL | `packages/notebook/src/history.ts` (`back`, `forward`, `checkSession`, `fetchBatch`, `onTextChange`) | `_history`, `_filtered`, `_cursor`, `_placeholder`, `_hasSession` are plain fields; one JS event loop, and `sharedModel.changed` reports synchronously, so no write can land mid-fetch |
| `vscode` `3f3380c` | ABSENT | `src/vs/workbench/contrib/notebook/browser/services/notebookKernelHistoryServiceImpl.ts` is **recently used kernels**, not input history | — |
| `vscode-jupyter` `f01d80c` | ABSENT | — | no input-history recall under `src/notebooks` |
| `intellij-community` `406a27a` | ABSENT | — | `jupyter/` is the file-type/language core; no history walk |
| `termux-app` `3df69d1` | ABSENT | `terminal-view/.../TerminalView.java` forwards arrows | the shell's readline owns recall; "history transcript" there is screen scrollback |
| `winlator` `fb66541` | ABSENT | — | no history surface |
| the shipped rootfs | PARTIAL | IPython `history.sqlite`, served by `execution_history` | the data source; no UI walk |

**Count:** 1 of 7 implements the walk, 1 of 7 supplies its data. The absence is not an argument against
the item: it is why this is a repair inside the one reference's own design, not a port.

## Implementation inventory

### `jupyterlab@7f0e690680a763d3c3db5dc0231803b0ba0e1e12`

| Concern | Files |
|---|---|
| Domain model | `packages/notebook/src/history.ts` — `_history`, `_filtered`, `_cursor`, `_placeholder` |
| Port / protocol | `executionHistory` request in `packages/services/src/kernel/default.ts` |
| Adapter | `history.ts` `fetchBatch` |
| UI entry point | `packages/notebook/src/actions.tsx` — `access-previous-history-entry`, `access-next-history-entry` |
| Persisted state | none (the kernel's own history database) |
| Empty / error / loading states | `updateEditor` returns on `!content`; `back` clamps at 0 |
| Accessibility specifics | none beyond the commands' keys |
| Edge cases it handles | duplicate runs collapsed, placeholder removed then pushed last (`setFilter`) |

### the shipped rootfs

| Concern | Files |
|---|---|
| Data | `/usr/local/lib/python3.12/site-packages/IPython/core/history.py` (`get_tail`, `sqlite` store) |
| Wire | `jupyter_server`'s `history_request` handler |

**Where they disagree:** jupyterlab can keep the fields plain because its model reports an edit
synchronously on the event loop, and its fetch suspends but its reset cannot interleave (there is no
other thread). Both premises are false here — `CodeCellField` reports on a 150 ms debounce, and the
walk runs on `applicationScope` (`Dispatchers.IO`) while `reset()` arrives on main. That disagreement
is the decision this item makes.

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the three fields live | `jupyterlab` → plain fields on the single-threaded loop; `jupyterlab` → no lock at all | Plain fields are the cheapest and cannot be wrong on one thread | Keep the fields, but guard them with the collaborator's own monitor: two threads reach them ([ADR-0185](../adr/0185-a-shared-mutable-site-is-confined-by-the-mechanism-its-invariant-needs.md)) |
| How a reset beats an in-flight walk | our own `AtomicReference<Walk>` (an immutable triple, published by compare-and-set); a `@Volatile` flag checked before writing; a dispatcher hop | CAS gives atomic publish but cannot include the cell write and needs a per-reset token for the null case; a flag is check-then-act; a hop makes `reset()` asynchronous and still unordered against the next tap | A monitor plus a generation counter the walk captures before it may suspend: one atomic step for cursor, tail, batch **and the write**, `reset()` stays synchronous, no suspension under the monitor |
| What a walk does when it lost the race | abandon silently; write and let `sourceReported` repair it | Writing leaves a cursor over a tail nobody re-read - the row's own harm | Abandon: nothing is published, nothing is written, `wrote` is untouched |
| Keeping the write in the atomic step | call `into` after the monitor (current); re-check the generation on the screen thread; hold the monitor across the field's own `edit` | The first is the defect; the second needs a dispatcher hop and a second ordering rule; the third keeps one mechanism and one rule | Hold the monitor across `into`: a reset that arrived first drops the write, one that arrives during it waits for the write to finish, so the entry can only reach the cell focused when the walk committed |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The walk itself | `app/src/main/java/com/jupydroid/app/ui/editor/NotebookHistory.kt` | `jupyterlab@7f0e690 packages/notebook/src/history.ts` | complete for the reference's behaviour (filtering, batching, forward-to-placeholder) |
| Ending a walk on a cell change | `NotebookHistory.reset` called from `EditorViewModel.cellFocusChanged` | `jupyterlab@7f0e690` keeps the session across cells (`history.ts:160-170`) | ours is a deliberate narrowing: the placeholder belongs to a cell |
| Confinement of the walk's state | same file: cursor, tail, batch and generation under `state`; the cell write still outside it | `jupyterlab` needs none | **present but racy** - the defect this item repairs |
| The relaunch proof | `.maestro/access-kernel-history-across-cells.yaml` ends at frame 06 | — | missing: nothing shows persistence or a fresh walk after a relaunch |

## Deviations

We do not transcribe jupyterlab's `_setByHistory` boolean as a flag; `wrote` compares the text, because
the editor reports on a delay (already documented at the field). We do not keep the session across a
cell change (already documented at `reset`).

## Open decisions

None. The mechanism is ADR-0185's existing decision; the reference question above is settled by
reading its code.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — (`KernelGateway.executionHistory` unchanged) |
| `data/<mechanism>` | — |
| `data/fake` | `FakeKernelGateway.executionHistory` unchanged; the gated doubles live in the test |
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/ui/editor/NotebookHistory.kt` |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/ui/editor/NotebookHistoryTest.kt` |
| instrumented tests | — (no control changes) |
| `.maestro/` flow + `scripts/` driver | `access-kernel-history-across-cells.yaml` + `access-kernel-history-across-cells-driver.sh` |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each.

- [x] T1 — The write is inside the monitor: a red test that starts `reset()` while the walk is inside
  `into`, asserts the reset cannot return before the write finishes, and asserts the entry reached the
  cell that held the caret and not the one focus moved to; then the minimal `commit` change and the
  corrected KDoc.
- [x] T2 — The relaunch half of the demo: `stopApp`/`launchApp`, frames `07` and `08`, run on
  `SM-X216B`, with the recollected settings restored.
- [ ] T3 — The row rewritten as the shipped capability, this file deleted, and the commit that closes
  the order ends with `Order-Done: 9`.

## Out of scope

The walk's user-visible rules (filtering, batch growth, forward-past-the-end) — they are jupyterlab's
and already covered by `NotebookHistoryTest`. The survey's inability to see `reset()`'s UI callers is
`JD-122`'s callable-reference gap, not this item's.
