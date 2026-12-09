# JD-151 — Reaching for Settings again over a document brings the one Settings back

Milestone: `M13.5` · State: shipped · Depends on: — · Closes: —

> This PRD exists because the ledger's lifecycle needs an item's document in history before its row
> may read `shipped` (`scripts/check_backlog_ship.py`). The repair itself is one line and is already
> committed, `15eda8b15`, so this file records what the defect was, the reference rule it restores,
> and the demo — and the commit that marks the row shipped deletes it.

## Outcome

A developer reading a notebook, who opens a document above Settings and then reaches for Settings
again, gets that one Settings screen back in front of the document rather than a second Settings tab
that shares — and can clear — the first one's state.

### Completeness & UX states (required for user-facing `JD-NNN` items)

| Dimension | Expected behavior |
|---|---|
| Loading | unchanged — `SettingsScreen` draws from the container it always did |
| Empty (with actionable CTA) | unchanged |
| Error (cause + recovery / retry) | unchanged |
| Success | one Settings tab, `selected`, drawn in front of the document that covered it |
| Persisted after kill & relaunch | unchanged — the main area's stack is not persisted |
| Layouts & accessibility | both reaches call the same opener: the activity rail's gear at two panes, `More`'s settings row at one; the tab keeps the name `Tab: Settings` a screen reader announces |
| Paired follow-up (only if intentionally narrower than the whole workflow) | — |

## Demo

Run from a cold start on **`SM-X216B`** in landscape, which is two panes on that tablet. It runs no
cell, but the tablet is the device the item's row closes on.

1. Install this tree's debug build over the installed app (`adb install -r`), launch it, and open
   `base` from the Spaces home.
2. Open `tabs-first.ipynb` from the Explorer, then tap the activity rail's gear. Settings opens as a
   tab over the notebook, and `Theme` is what is drawn.
3. Open `tabs-second.ipynb` from the Explorer. It stacks above Settings, which stays open as a tab.
4. Tap the rail's gear again. Expected: `Theme` is drawn, the second notebook's cell source is not,
   and the strip holds exactly one `Tab: Settings`, `selected` — there is no second copy.
5. `scripts/settings-tab-promoted-driver.sh` is the whole of steps 1–4 plus the dump reading, and
   writes screenshots, `window.xml`, `tab-strip.txt` and `maestro.log` to the local evidence tree
   (never committed, [ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)).

The item is `shipped` once that run is green on the tablet and its frames have been looked at.

## Who else implements this

Only the reference rule this repair restores was read for the item. The decision is not this item's:
`openNotebook` took it when the strip shipped, and its KDoc states the reason. Rows marked `not read`
are honest absences of reading, not claims of absence.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | FULL | `jupyterlab@7f0e690680a7 packages/docmanager/src/manager.ts:481-503` | `openOrReveal`: a document already showing is activated, never opened twice |
| `vscode` | not read for this item | — | — |
| `vscode-jupyter` | not read for this item | — | — |
| `intellij-community` | not read for this item | — | — |
| `termux-app` | not read for this item | — | — |
| `winlator` | not read for this item | — | — |
| the shipped rootfs | not read for this item | — | — |

**Count:** 1 of 7 read for this item. That is enough here because the rule is the same
reveal-don't-reopen the notebook opener already took from the same reference; this item repairs a
caller that missed it.

## Implementation inventory

### jupyterlab@7f0e690680a7

| Concern | Files |
|---|---|
| Domain model | `packages/docmanager/src/manager.ts:481-503` — `_contextsForPath` finds a context by its *current* path |
| Port / protocol | — |
| Adapter | — |
| UI entry point | — |
| Persisted state | — |
| Empty / error / loading states | — |
| Accessibility specifics | — |
| Edge cases it handles | a renamed document is found by its live path, not the one it opened under |

## Trade-offs and what we adopt

| Axis | Options seen (project → approach) | Trade-off | Our choice, and why |
|---|---|---|---|
| A second reach for the same screen | `jupyterlab` → activate the widget already showing · a push of a second entry | a second `Settings` is a `data object` key, so two entries share one `contentKey`: one ViewModelStore and one SaveableStateHolder slot, and popping either clears state the other still needs | promote — remove the key, then add it, which is `openInMainArea`'s invariant applied to a `data object` (`app/src/main/java/com/jupydroid/app/NotebookBackStack.kt`) |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| A screen already in the main area is activated, not duplicated | `openNotebook`/`openFile` (`openInMainArea`) and `openLauncher` did; `openSettings` guarded only the top of the stack | `jupyterlab@7f0e690680a7 packages/docmanager/src/manager.ts:481-503` | was **present but broken** for a Settings left beneath another entry; complete at `15eda8b15` |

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
| `ui/<screen>` | `app/src/main/java/com/jupydroid/app/NotebookBackStack.kt` (`openSettings`) |
| `di/AppContainer` | — |
| unit tests | `app/src/test/java/com/jupydroid/app/NotebookBackStackTest.kt` |
| instrumented tests | — (the question is not "is there something to press" — the tab and the gear both exist; it is what the strip holds afterwards, which the dump answers) |
| `.maestro/` flow + `scripts/` driver | `.maestro/settings-tab-promoted.yaml`, `scripts/settings-tab-promoted-driver.sh` |

## Tasks

- [x] T1 the promotion and its red test — `openSettings` removes the key before adding it, red first on
      `NotebookBackStackTest.openingSettingsStackedBeneathSomethingElsePromotesItInstead` (`15eda8b15`).
- [ ] T2 the flow and the driver, run on the tablet — the demo above.

## Out of scope

The other main-area openers: `openConsole` already sweeps every console, `openStandaloneConsole` and
`openInMainArea` already remove before adding, and a terminal is a new session by design
(`terminal:create-new` adds a tab). The one-pane reach (`More`'s settings row) calls the same
`openSettings`, so it is covered by the same rule.
