# JD-129 — A renamed notebook's row carries its mark when its tab carries the new title

Milestone: `M13` · State: in-progress · Depends on: — · Closes: —

> Delete this file when the item ships ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

Renaming the document a tab shows moves the browser row's mark in the same composition as the tab
title. The renamed row is `selected` without the user navigating anywhere else first.

## Demo

Run on `SM-X216B` (rule 2's device), two panes, then view every screenshot:

1. Cold start, enter the base Space, open `Switch Alpha.ipynb` from the browser; its row is marked
   and the tab reads its name.
2. Long-press the tab, choose `Rename…`, type `Switch Alpha Renamed`, confirm.
3. The tab reads `Switch Alpha Renamed.ipynb` and the browser's row for it is marked `selected` in
   the same frame — no tap, no navigation between the two.
4. Rename it back to `Switch Alpha`, so the workspace is left as found.

The instrumented class is the same claim at the semantics layer:
`OpenDocumentMarkingTest#aRenamedTabMarksTheRowItsFileMovedTo` red before the change and green after
it; `aClosedTabsLivePathStopsAnswering` stays green.

## Who else implements this

The mark is the browser's answer to "which row is the document the main area is showing". The
references differ on who owns it; the two with a browser are the only rows with a real answer.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | PRESENT | `packages/filebrowser/src/listing.ts:2641-2656` | after the rename it selects the file by its new name (`_selectItemByName(finalFilename)`), so the browser is told rather than left to infer |
| `vscode@3f3380c668d0` | PARTIAL | `src/vs/workbench/contrib/files/browser/views/explorerViewer.ts:412` | renames the tree element in place (`modelElement.rename(newElement)`), so the selected node object survives; the explorer's selection is the tree's, not an open-document mark |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | — | contributes no explorer; the file browser is vscode's |
| `intellij-community@406a27a8da07` | PARTIAL | `platform/lang-impl/src/com/intellij/ide/projectView/impl/AbstractProjectViewPane.java:293,:339` | `updateFromRoot` on a PSI change plus `select(element, file, requestFocus)`; again the tree's explicit selection, not an open-document mark |
| `termux-app@3df69d1da197` | ABSENT | — | a terminal front end, no file browser |
| `winlator@fb66541b93a4` | ABSENT | — | no document browser |
| the shipped rootfs | ABSENT | — | ships the workspace, not a UI |

**Count:** 2 of 7 implement a browser that follows a rename, 1 by telling the browser the new name
(`jupyterlab`) and 1 by keeping the renamed element in the tree (`vscode`). Ours already ports the
first: `MainAreaTabStrip`'s rename writes the new path into `openDocumentPaths`. The defect is that
the browser never re-reads it.

## Implementation inventory

No new reference code is ported; the surface already exists and this item repairs its read.

| Concern | Files |
|---|---|
| The mark's source of truth | `app/src/main/java/com/jupydroid/app/Navigation.kt:156` — `openDocumentPath` = the top key's `liveDocumentPath(openDocumentPaths)`, `twoPane`-gated |
| Where it is handed to the browser | `app/src/main/java/com/jupydroid/app/WorkspaceDestinations.kt:98` (`WorkspaceChrome.openDocumentPath`) and `:217` (`ExplorerDestination` → `ShellSidePane`) |
| Where the row reads it | `app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerScreen.kt:250` — `isOpen = entry.path == openDocumentPath`, mapped to `selected` at `:433` |
| What writes the path | `app/src/main/java/com/jupydroid/app/ui/shell/MainAreaTabStrip.kt:168` (the strip's rename) and `app/src/main/java/com/jupydroid/app/WorkspaceDestinations.kt:367` (`onNotebookMoved`) |
| Why a read outside the entry is not enough | `f85ee3e04` turned `WorkspaceChrome.sidePanel` into a lambda for the same reason; `Navigation.kt:225` is the shape, and `SidePaneNavigationTest.theRailSwapsTheFileBrowserForTheTableOfContents` pins it |
| The failing claim | `app/src/androidTest/java/com/jupydroid/app/OpenDocumentMarkingTest.kt:51` |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Where the browser reads the path | the current plain `String?` in `WorkspaceChrome`; a lambda invoked where the pane composes; a subscribable holder passed down | the plain value is read when the entry's content is built, so a change with no navigation never reaches the browser; a holder is a new type for one fact | the lambda: it is the shape `sidePanel` already uses and the code comment there explains, it captures the state objects rather than their values, and it keeps `ShellSidePane`'s parameters unchanged |
| Where to fix | the test waits for the mark; the browser reads the path where it composes | a wait would make the test pass while the user still sees a stale mark until they navigate | the production read; the test's assertion is the contract and is left alone |
| The other plain values in `WorkspaceChrome` | convert all of them; only `openDocumentPath` | `browseRequest`, `revealRequest` and `browsedDirectory` change together with a navigation or a new activity, and `twoPane` with the window; no defect is known on them | only `openDocumentPath`; a sweep of the rest is not this item's measurement |

## Gap analysis — what we already have vs the references

| Concern | Ours today (file) | Best reference (`project@sha path`) | Gap |
|---|---|---|---|
| The rename writes the live path | `MainAreaTabStrip.kt:168`, `WorkspaceDestinations.kt:367` | `jupyterlab@7f0e690680a7 packages/filebrowser/src/listing.ts:2653` | present and complete |
| The browser applies it | `WorkspaceChrome.openDocumentPath` read in `ExplorerDestination` | `listing.ts:2653` tells the browser the new name | **present but unreachable**: the value is read where the entry is built, so a map-only change never recomposes the browser |
| The row's semantics | `ExplorerScreen.kt:250,433` | `listing.ts:153` `jp-mod-selected` | present and complete |

Ours is present and partial: the data moves, the view does not hear it.

## Deviations

The reference tells the browser the new name at the moment of the rename (`_selectItemByName`). Ours
keeps one source, `openDocumentPaths`, and makes the browser read it where it composes, which also
covers a move that lands while the document is not on screen. That is stricter than the reference,
not a shortcut.

## Open decisions

None: the reference row and the code's own `sidePanel` precedent settle both the source of truth and
the shape of the read.

## Surface

| Layer | Files |
|---|---|
| `domain/model` | — |
| `domain/port` | — |
| `data/<mechanism>` | — |
| `data/fake` | — |
| `ui/<screen>` | `ui/explorer/ExplorerScreen.kt` (unchanged: it already reads what it is given) |
| `di/AppContainer` | — |
| unit tests | — |
| instrumented tests | `app/src/androidTest/java/com/jupydroid/app/OpenDocumentMarkingTest.kt` |
| `.maestro/` flow + `scripts/` driver | a new flow under `.maestro/`, run on the tablet |

The production change is in the composition root: `Navigation.kt` (the lambda), `WorkspaceDestinations.kt`
(the type and the one read).

## Tasks

- [ ] T1 — Read the open path where the browser composes: `WorkspaceChrome.openDocumentPath` becomes
  `() -> String?`, `Navigation.kt` passes the lambda over the state, and `ExplorerDestination`
  invokes it; red is `OpenDocumentMarkingTest#aRenamedTabMarksTheRowItsFileMovedTo` on `SM-X216B`,
  green is that class, plus the rename flow's marked row, then the PRD is deleted and the row
  becomes `shipped`.

## Out of scope

- The other `WorkspaceChrome` values: no stale read is measured on them (they change with a
  navigation or a new activity).
- Marking a background tab's row: the row mark is the top document's, and a background tab re-reports
  its path when it composes.
