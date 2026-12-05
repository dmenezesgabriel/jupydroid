# JD-111 — Control flow stays inside the stated two levels

Milestone: `M13` · State: in-progress · Depends on: — · Closes: `GAP-215`

## Outcome

The `NestedControlFlowDepth` census reports zero findings with every baseline set aside at
`allowedDepth: 2`, so a new function nested three levels deep fails the commit gate instead of
landing in a baseline.

## Demo

The item changes no screen, so the item's own demo is its measurement plus a smoke run that proves
the app still works; it runs on **`SM-X216B`** because it opens a Space and runs a cell, and an
x86_64 emulator would echo the cell's source back (`FakeKernelGateway`,
[ADR-0003](../adr/0003-musl-not-glibc-and-arm64-only-at-runtime.md)).

1. On the host: the census reads the per-compilation detekt reports with every
   `detekt-baseline-*.xml` moved aside and prints `0` findings for every module and source set, an
   empty depth histogram and `0` for `NestedControlFlowDepth:` ids across the eleven baselines.
2. On the tablet, from a cold start: launch, open the `base` Space, open a notebook, edit a cell,
   run it on the real kernel and see its output; open a terminal and run `pwd`.
3. Kill and relaunch: the same census is still zero and the app still opens the notebook.

Evidence (screenshots, dumps, `maestro.log`, `logcat`) stays local and is never committed
([ADR-0132](../adr/0132-evidence-is-local-and-reproduction-is-a-tested-script.md)); the commit body
carries the census counts and what the frames showed.

## Who else implements this

**Every reference gets a row, including the ones that do not have it.** Verified in
[`../research/parity-ledger.md`](../research/parity-ledger.md) §Object calisthenics by reading the
configurations, not by memory; the pinned SHAs are in [`../README.md`](../README.md).

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab` | ABSENT | `switch-exhaustiveness-check: error` in its ESLint config | Exhaustive `switch` arms; no nesting limit |
| `vscode` | ABSENT | `naming-convention` limited to PascalCase classes | Hygiene filters, no control-flow rule |
| `vscode-jupyter` | ABSENT | prettier + `@typescript-eslint` defaults | Formatting rules only |
| `intellij-community` | ABSENT | `.editorconfig` + fatal-errors-only Qodana profile | Formats indentation; its own tree nests freely |
| `termux-app` | ABSENT | `.editorconfig` + Android lint defaults | No control-flow rule |
| `winlator` | ABSENT | no lint configuration | No workflows, no lint |
| `jediterm` | ABSENT | `ij_any_else_on_new_line` places the `else` | Placement, not nesting |
| the shipped rootfs | n/a | a Python artifact the gates watch | Not a watcher (`AUD-011`) |

**Count:** 0 of 7 enforce a nesting depth; the closest mechanism anywhere is `jupyterlab`'s
exhaustive-switch check, which answers the `else ->` half of `JD-110`, not depth. Adoption is this
repository's own stated style (`AGENTS.md`, code style: "Max 2 levels of indentation"), so the task
is repair, not a port.

## Implementation inventory

No reference has the rule, so the inventory is ours.

| Concern | File |
|---|---|
| The predicate, one finding per function at its deepest nesting | `detekt-rules/src/main/kotlin/com/jupydroid/detekt/NestedControlFlowDepth.kt` |
| What counts and what does not, pinned as Kotlin | `detekt-rules/src/test/resources/cases/NestedControlFlow.kt` |
| Activation and the adopted depth | `config/detekt/detekt.yml` (`jupydroid.NestedControlFlowDepth.allowedDepth: 2`) |
| The ratchet, one per compilation | `app/detekt-baseline-{debug,debugUnitTest,debugAndroidTest}.xml`, `extension-api/…`, `extensions/{git,ai}/…`, `detekt-rules/…` |
| The report reader a census builds on | `scripts/read_calisthenics_census.py` and `scripts/read_calisthenics_census_test.py` |
| The gate that runs it | the per-compilation detekt tasks named in `.pre-commit-config.yaml` |

## Trade-offs and what we adopt

The repair shapes are
[ADR-0188](../adr/0188-a-function-past-two-levels-hands-its-inner-block-to-a-named-unit.md); one row
per decision:

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Adopted depth | 1 (the audit's stricter wording, 2,334 findings) vs 2 (the stated rule, 648 findings) | Depth 1 flattens every single-construct function; depth 2 leaves the flat one- and two-level shapes alone | **2** — it is the rule `AGENTS.md` states, it is already the config's value, and depth 3+ is the debt `GAP-215` measured |
| A branch that exits | invert the condition vs guard clause + early return | Inverting swaps which path is indented and keeps two paths | Guard clause; the happy path stays on the left margin |
| A block that does not exit | wrap it in a lambda vs extract a named function/composable | A lambda adds a level to the predicate; a named declaration starts a fresh count | Extract a named unit whose name states the behaviour |
| A `forEach { if (…) … }` | keep the `if` vs filter first | Filtering re-walks a collection that a StateFlow/list already holds, and can reorder side effects | Filter/`mapNotNull`/`takeIf` only where evaluation order is unchanged; otherwise a named helper |
| A `buildJsonObject` tree | nested builder lambdas vs named sub-builders | A sub-builder is another name, but it is the unit the file already uses | Named sub-builder or a filter chain |
| Ordering | one rule-wide sweep vs area slices | A sweep touches hundreds of files and cannot be reviewed | `src/main` by area, then the lambda-driven tail apart, then the test sources |
| Test sources | exempt them vs the same shapes | Exempting leaves half the debt and a second standard | Same shapes; extraction must not change what a test asserts |

## Gap analysis — what we already have vs the references

| Concern | Ours today | Best reference | Gap |
|---|---|---|---|
| The predicate | `NestedControlFlowDepth.kt` + `NestedControlFlow.kt` | none has one | present and complete |
| The rule in the gate | active at `allowedDepth: 2`, per-compilation tasks | — | present and complete |
| The debt | 611 findings, and eleven baselines holding 644 `NestedControlFlowDepth:` ids — 33 of them stale, naming a function that no longer nests that deep: `:app` main 211, test 100, androidTest 239; `:extensions:ai` main 25, test 31; `:extensions:git` main 1, test 2; `:extension-api` main 1, test 1; `:detekt-rules` and `:call-graph` none | — | present and **suppressed by baselines** |
| The census | `scripts/read_calisthenics_census.py` reads the same reports for both rules and prints the depth histogram and each rule's baseline ids | — | present and complete |

The `:app` main debt by area: `ui` 146 (editor 64, shell 25, spaces 14, explorer 11, terminal 8,
settings 8, environments 4, launcher 4, console 3, fileeditor 2, dialogs and breadcrumb 3), `data` 46,
root files 9, `syntax` 3, `terminal` 3, `domain` 3, `richtext` 1.

## Deviations

- **No reference port.** None of the seven has a nesting-depth rule, so there is nothing to copy;
  the shapes are fixed by
  [ADR-0188](../adr/0188-a-function-past-two-levels-hands-its-inner-block-to-a-named-unit.md).
- **Lambdas count.** The predicate adds a level for every lambda, so a Compose content block and a
  `buildJsonObject` builder nest a function even without an `if`. That is the rule as adopted, and
  the tail it creates is sequenced as its own slices rather than folded into the control-flow
  repairs.
- **No predicate change.** The rule and its fixture are the oracle; a site that reads worse after a
  mechanical repair is repaired again, not exempted.

## Open decisions

All settled before the work began:

- **Adopted depth** — 2, the config's value and the stated rule; depth 3+ is the debt.
- **The repair shapes** —
  [ADR-0188](../adr/0188-a-function-past-two-levels-hands-its-inner-block-to-a-named-unit.md).
- **Census tooling** — `scripts/read_calisthenics_census.py` prints the `NoElse` leaves and the
  `NestedControlFlowDepth` findings per module and source set, the depth histogram, and the ids each
  rule still has in the baselines; it refuses to print a zero from no report. Every commit body quotes
  the same command.
- **Ordering** — `src/main` by area, the lambda-driven Compose and `buildJsonObject` tail apart,
  then `src/test` and `src/androidTest`, then the extension modules' test sources.
- **Evidence** — one measurement plus one smoke flow; the Demo above closes the item.

## Surface

| Layer | Files |
|---|---|
| `detekt-rules` | `NestedControlFlowDepth.kt`, `NestedControlFlow.kt` (unchanged; the predicate is the oracle) |
| `config/` | `config/detekt/detekt.yml` (unchanged) |
| baselines | 11 × `*/detekt-baseline-<compilation>.xml` — only `NestedControlFlowDepth:` ids are removed |
| `scripts/` | the census reader and its test, extended |
| `domain` / `data` / `ui` / `terminal` / `syntax` | every remaining depth-3+ site, by area |
| unit tests | the existing suite is the oracle; a site with no coverage gets a characterization test first |
| instrumented tests | `compileDebugAndroidTestKotlin` stays in the gate; the demo runs a flow on the tablet |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each. Each task deletes the
`NestedControlFlowDepth:` ids of the files it fixed and re-signs the `OneDotPerExpression:` ids the
same edit rewrote or drops the expression of — that rule's id *is* the expression's text — and adds
none; the ratchet tightens as the work lands. An id whose function no longer nests sits in the
baseline until a task visits its file, and the close removes the last of them.

- [x] T1 — Write this PRD and
  [ADR-0188](../adr/0188-a-function-past-two-levels-hands-its-inner-block-to-a-named-unit.md).
- [x] T2 — Extend the census reader and its tests: count `NestedControlFlowDepth` findings per module
  and source set, print the depth histogram, and report the ids the baselines still hold; refuse a
  zero with no report read.
- [x] T3 — `app` root files, `domain`, `syntax`, `glob`, `richtext`, `terminal`: 19 sites.
- [x] T4 — `app/data` (space, disk, http, asset, intent): 46 sites.
- [x] T5 — `app/ui/editor` plain control-flow sites: guard clauses and extracted arm/loop bodies.
- [x] T6 — `app/ui` shell, spaces and explorer: the 12 sites that are not `@Composable` —
  `ExplorerViewModel` (`goTo`, `move`, `relistAfter`), `CatalogInstallsViewModel` (`collectInstall`,
  `dismiss`, `updateRow`), `SpacesViewModel` (`create`, `readSpaceSettings`),
  `RunningPanelViewModel` (`shutdownAllSessions`, `shutdownAllTerminals`), `searchResults` and
  `recentsSection`. The 38 `@Composable` content trees in these three packages are T9's.
- [x] T7 — `app/ui` terminal, settings, environments, launcher, console, fileeditor, dialogs: 32
  sites.
- [x] T8 — The Compose content-block tail `T5` deferred in `app/ui/editor`: each past-limit block
  becomes a named private composable.
- [x] T9 — The Compose content-block tail `T6`/`T7` deferred in the other `app/ui` packages: the 38
  `@Composable` content trees of shell, spaces and explorer first, each past-limit block becoming
  a named private composable.
- [x] T10 — `app/data` and `app/domain` (`buildJsonObject` trees and the collection-lambda tails):
  measured clean by T4's and T3's slices, so the five stale ids naming those files left the baseline.
- [x] T11 — Extension main sources: `extensions/ai` (25), `extension-api` (1), `extensions/git` (1).
- [x] T12a — `app/src/test` `data` (57).
- [x] T12b — `app/src/test` `ui`, `domain`, `terminal`, `architecture`, `di` (43).
- [x] T13a — `app/src/androidTest` `ui/editor`, the composition fixtures: one shared rule fixture
  (`ui/ThemedContent.kt`: `setThemedContent`, `setThemedContent(darkTheme, …)` and
  `setThemedContentAt(size, …)`) replaces the `setContent { JupydroidTheme { … } }` stack almost
  every fixture repeats, and every site whose overrun is only that stack flattens to the allowed
  depth. The wrapper is applied once because it is one environment, not 56 one-use private
  composables each naming the same two lines.
- [x] T13b1 — `app/src/androidTest` `ui/editor`, the fixtures and measurement helpers the theme
  fixture cannot flatten (22 findings, 17 files): `AppendedCellRevealTest`, `BreakpointGutterTapTest`,
  `CellEditorBoxTest`, `CellOutputImageTest`, `CellOutputsViewTest` (3), `CellSourceTrackingTest`,
  `CodeCellFieldMagicTest`, `CompletionPopupAnchorTest`, `DiagnosticMarkTapTest`,
  `DiagnosticSquiggleDrawTest` (3), `KeyboardRequestProbe`, `LandingOnAMatchTest`,
  `MarkdownCellFieldTest`, `RichTextImageTest` (2), `SignatureHelpPopupTest`, `SymbolInfoPopupTest`,
  `WorkspaceLinksFollowedTest`. Each file's frame becomes a named private `@Composable`, and each
  scan a named predicate.
- [x] T13b2 — `app/src/androidTest` `ui/editor`, the tests that compose their own frame inline
  (22 findings, 12 files): `AddCellFooterTest`, `CellHeaderTest` (5), `CellTypeControlTest`,
  `CodeCellFieldFontSizeTest`, `CodeCellFieldNameTest`, `CodeCellFieldWrapTest`,
  `EditorCloseGateTest`, `KernelIndicatorTest`, `MarkdownCellTest` (4), `NotebookBreadcrumbTest`,
  `NotebookLetterKeyTest` (2), `SymbolRowTest` (3). Each arrangement becomes a named private
  `@Composable` whose callbacks are parameters; the two Ctrl+Shift key sites use
  `withKeysDown(listOf(...))`.
- [x] T14a — `app/src/androidTest` console, fileeditor, settings, spaces (43 findings, 21 files), with the
  two shared fixtures the instrumented tree needs: `saveEvidenceScreenshot` for the PNG-then-`/sdcard`
  stack four console tests each spelled out, and `AtPhoneWidth` for the width-then-font-scale window four
  font-scale tests each spelled out. Each fixture gets its own instrumented test.
- [x] T14b — `app/src/androidTest` shell (37 findings, 31 files): the two-pane and key-row arrangements
  (`WindowKeyRowTest`, `ChatSidePanelTest.showBesideAPane`) and the three font-scale helpers that draw
  their own theme.
- [x] T15a — `app/src/androidTest` `data/space` (23 findings, 12 files): the probes' `use {
  while { if { … } } }` walks, the `coroutineScope`/`launch`/`for` writer fan-out, and the one
  collection lambda inside each `runBlocking { try { … } }` — each block handed to a named unit.
- [x] T15b — `app/src/androidTest` root, the tests behind the app's start (24 findings, 22 files):
  the repeated `[ForcedSize] { JupydroidTheme { MainNavigation(AppContainer(…), twoPane) } }` stack
  becomes one `startAppAt` fixture — the environment is one, as the theme fixture already is —
  and the two test bodies past the limit (`openingAConsoleFromTheKernelMenu…`, `openTwoFiles`) hand
  their arrange block to a named unit.
- [x] T15c — `app/src/androidTest` root, the screen tests that compose no app container (21
  findings, 10 files): `TerminalCanvasTest` (6), `LauncherScreenTest` (4),
  `InotifyWorkspaceWatcherTest` (3), `TerminalExtraKeysRowTest` (2), and the six singles
  (`AppWindowTest`, `ShellSidePaneTest`, `TerminalActionsMenuTest`, `TerminalLinkTapTest`,
  `TerminalPaneScreenTest`, `TerminalSelectionTest`).
- [x] T15d — `app/src/androidTest` `ui`, `ui/explorer` and `theme` (19 findings, 15 files): the
  dialog and font-scale frames become named private composables, and `ScreenBounds`/
  `ScrollUntilFound`'s walks become named predicates.
- [x] T16 — Extension test sources: `extensions/ai` (31), `extension-api` (1), `extensions/git` (2):
  the collectors, waits, JSON entries and import scans become the units they perform
  (`TranscriptCollection.kt` holds the shared collector), and the `OneDotPerExpression:` ids those
  edits re-sign follow.
- [ ] T17 — Close: no `NestedControlFlowDepth:` id remains in any baseline, the census is zero at
  `allowedDepth: 2` with the baselines aside, a throwaway depth-3 function fails the gate, and the
  Demo runs.

## Out of scope

- `JD-112` and `JD-113` — the other two calisthenics rules; each is its own item.
- A new detekt rule or a change to `NestedControlFlowDepth`'s predicate or fixture; the rule is the
  oracle.
- Flattening depth 2, which the stated rule allows.
- Removing parameters, renaming APIs or changing user-visible behavior; conversions stay
  behavior-preserving.
