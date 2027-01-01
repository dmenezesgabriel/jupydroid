# OPS-027 — The tree loses the weight no feature uses

Milestone: `M13.5` · State: open · Depends on: — · Closes: `GAP-243`

> An OPS item ([ADR-0122](../adr/0122-work-that-ships-no-app-capability-is-an-ops-item.md)): it
> changes the repository, not the app. It runs no Maestro flow; what stands in for the device is the
> command that reproduces each measurement.
>
> Delete this file when the item ships
> ([ADR-0001](../adr/0001-split-durable-decisions-from-ephemeral-build-evidence.md)).

## Outcome

Every size rule the working agreement states is enforced by a gate that measures the thing the rule
says — no Kotlin file over 500 physical lines, no `LongParameterList` in the detekt baseline, no
forwarding function that hides nothing, and one copy of each script helper — with the flow suite
still green on the tablet afterwards.

## The four censuses, run on `61f6da0bf`

Each number below was produced by the command beside it, in the session that wrote this PRD. They
disagree with `GAP-243`'s because the tree grew; the command, not the number, is the record.

| Census | Result | Command |
|---|---|---|
| Exact pass-through functions | **74** (was 67), 36 of them in `data/space/` | `uv run .claude/skills/find-pass-through-functions/scripts/find_pass_through.py app/src/main` |
| `LongParameterList` in the debug baseline | **88** — **57 `@Composable`**, 31 classes/functions | `grep -c LongParameterList app/detekt-baseline-debug.xml` |
| Test-side `LongParameterList` | 6 unit-test, 3 androidTest | `for f in app/detekt-baseline-debugUnitTest.xml app/detekt-baseline-debugAndroidTest.xml; do grep -c LongParameterList $f; done` |
| Kotlin files over 500 **physical** lines | **6 in `main`**, **20 in `test`/`androidTest`** | `find app/src -name '*.kt' -exec wc -l {} + \| awk '$1>500 && $2!="total"'` |
| Script and flow tree | **137,475 lines / 2,115 files** (`scripts` 923 files / 87,778 lines; `.maestro` 920 flows / 49,697 lines) | `git ls-files -z scripts .maestro \| xargs -0 wc -l` |
| Duplicated shell function names | **48** names over 2+ files, **1,804** lines inside the copies | the census script T16 adds |

The six `main` files: `StdioLanguageServer.kt` 529, `WorkspaceDestinations.kt` 513, `FindTopBar.kt`
512, `ExplorerScreen.kt` 511, `EditorScreen.kt` 503, `CodeCellField.kt` 502. The gate does not see
them because **`scripts/check-file-line-length.sh` counts non-blank lines** (`awk 'NF'`), while
`AGENTS.md` rule 6 says "files under 500 lines" — 496, 476, 488 and 500 non-blank against 513, 512,
511 and 503 physical.

### The pass-through classification

The 74 split three ways, which is the whole judgement this item makes:

| Target of the forwarding call | Count | What it is | Verdict |
|---|---|---|---|
| a stable constructor property (`positions.hover`, `ring.scrollDownOneLine`, `packed.findStartOfColumn`, `delegate.append`) | 43 | a decorator whose only job is another field's | replaceable by Kotlin's `by` where the target implements the port; delete where the target is a value with no port |
| a target computed per call (`issued.gatewayKnowing(session).execute`, `resolveDebugger(session).evaluate`) | 11 | routing — the call is because the target depends on the argument | survives; it hides a real decision |
| a constructor or a file-local function (`BaseSpaceNotebookExporter(...)`, `walk`) | 20 | a factory or a two-name path to one function | inline unless the name states a unit the constructor does not |

`principle-modules-should-be-deep` is the test: a wrapper survives only if it hides something the
caller would otherwise repeat.

### The one trap that shapes T16–T19

Flows are referenced by **prefix**, not by filename: `scripts/text-output-url-driver.sh` sets
`FLOWS="$ROOT/.maestro/text-output-url"` and appends `-partN`. A basename reference count calls 339
of the 920 flows orphaned; they are not. Any retirement census must match the prefix a driver
builds, or it deletes live coverage.

## Demo

An OPS item runs no flow, so the demo is the six commands above plus the two below, each runnable in
a fresh clone:

1. `find app/src -name '*.kt' -exec wc -l {} + | awk '$1>500 && $2!="total"'` prints nothing.
2. `grep -c LongParameterList app/detekt-baseline-debug.xml` answers `0`.
3. The pass-through census answers only the rows the PRD classifies as surviving, and its count of
   the other two classes is `0`.
4. `git ls-files -z scripts .maestro | xargs -0 wc -l` is materially below 137,475, with each
   removed flow named in a commit body beside the flow that replaced it.
5. `ANDROID_SERIAL=<tablet> scripts/run-all-flows.sh` — the consolidated suite, green, on `SM-X216B`
   (the flows that run cells prove nothing on x86_64; `AGENTS.md` rule 2).

## Who else implements this

Every reference has none of it as a gate. Verified by reading the clones today, not by memory.

| Reference | Has it | Entry points | Approach in one line |
|---|---|---|---|
| `jupyterlab@7f0e690680a7` | ABSENT | `pyproject.toml:348` | ruff `line-length = 100` only; no file length, parameter count or wrapper rule |
| `vscode@3f3380c668d0` | ABSENT | `eslint.config.js` | no `max-lines`, `max-params` or `complexity` rule enabled |
| `vscode-jupyter@f01d80ca0aa0` | ABSENT | `.eslintrc.js` | same |
| `intellij-community@406a27a8da07` | PARTIAL | `.editorconfig:8`, `.idea/inspectionProfiles/` | `max_line_length = 140`; `TooManyParameters` exists as an inspection but is not enabled in the default or CI profile |
| `termux-app@3df69d1da197` | ABSENT | — | no detekt, ktlint or editorconfig limit |
| `winlator@fb66541b93a4` | ABSENT | — | same |
| the shipped rootfs | ABSENT | — | no size gate over its Python |

**Count:** 0 of 7 enforce a file-length or parameter-count gate; 1 enforces line length. What that
says: this is the repository's own hygiene rule, stricter than every reference, and the repair is
ours to design rather than to port.

## Implementation inventory

The files an executing session must open, by task.

| Concern | Files |
|---|---|
| The gate that under-measures | `scripts/check-file-line-length.sh` (`awk 'NF'`), `.pre-commit-config.yaml:32-36` (`file-line-length` hook), `AGENTS.md` tooling table |
| Files over the physical limit (`main`) | `app/src/main/java/com/jupydroid/app/data/space/StdioLanguageServer.kt`, `…/app/WorkspaceDestinations.kt`, `…/ui/editor/FindTopBar.kt`, `…/ui/explorer/ExplorerScreen.kt`, `…/ui/editor/EditorScreen.kt`, `…/ui/editor/CodeCellField.kt` |
| Files over the physical limit (`test`) | the 20 named in the outcome table's `find`, largest `NotebookBackStackTest.kt` 620 |
| The parameter lists | `app/detekt-baseline-debug.xml` (88), `app/detekt-baseline-debugUnitTest.xml` (6), `app/detekt-baseline-debugAndroidTest.xml` (3), `config/detekt/detekt.yml` (`LongParameterList` is at its defaults: function 6, constructor 7, defaulted parameters counted) |
| The decorators | `app/src/main/java/com/jupydroid/app/data/space/BaseSpaceKernelGateway.kt`, `BaseSpaceKernelDebugger.kt`, `StdioLanguageServer.kt`, `AndroidBaseSpaceKernel.kt`, `…/ui/editor/NotebookKernel.kt`, `…/ui/terminal/TerminalPaneViewModel.kt` |
| The script helpers | `scripts/maestro-run.sh` (the one shared library, 437 lines), `scripts/java-home.sh`, `scripts/rotation-reads.sh`, `scripts/space-server.sh`, `scripts/driver-rules.sh` |
| The suite that proves coverage | `scripts/run-all-flows.sh`, `scripts/driver-rules.sh`, `scripts/shard_flows.py` |

## Trade-offs and what we adopt

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| What "500 lines" measures | non-blank lines (today); physical lines; lines of code minus comments | non-blank is what the gate does and it under-reports by up to 15 lines/file; physical is what `AGENTS.md` says and what `wc -l` answers; excluding comments invites a parser | **physical**, and the gate moves to Python with a test — the rule then measures what it states, and one place decides it |
| When the gate flips | before the splits; after them; with them | before leaves `main` red for twenty commits; with them makes one unreviewably large commit; after keeps every commit green | **after** the tree already complies, with the gate's test red first in its own commit |
| Shortening a `@Composable` signature | a parameter holder (state + `*Actions`); splitting the composable; per-composable judgement | a holder allocated at the call site is an unstable argument and defeats skipping — a frame-path cost JD-145 just paid down; splitting adds no type but pushes the callbacks down a level | **a holder, measured on one pilot before mass churn**; the ADR fixes the rule and the pilot's frame numbers are its evidence. Where a composable's parameters are not cohesive, the split wins and the ADR says when |
| Shortening a non-composable signature | parameter object; a builder; grouping by the object that already owns the values | parameter objects over 7 fields recreate the same smell; grouping by owner usually removes the function instead | the owner — `NotebookDocument`, `NotebookKernel` and `SpaceServer` already hold the values, so the call site passes one object |
| A pass-through function | delete; `by` delegation; keep with a comment | Kotlin's `by` is the language's own answer and removes the whole class of copies; deleting an adapter's method is impossible where a port requires it | **`by`** where the target is a field implementing the port; **delete by inlining** where it is a value with no port; **keep** the 11 routers and say why in the class doc |
| Script consolidation depth | helpers only; also retire drivers and flows | a retired driver is the only reproduction script for a shipped item's evidence, which is local by ADR-0132; but a duplicated helper is a divergence waiting to happen | **helpers first**; retirement only where a named replacement proves the same coverage in the same commit body |
| Commit shape for the splits | one commit per file; one per class of file | per file is 26 gate runs; per class is one reviewable move with no behaviour change | **one commit per class** (`main`, then test files by area), each proven by `wc -l` and the suite |

## Gap analysis — what we already have vs what the item needs

| Concern | Ours today (file) | Needed | Gap |
|---|---|---|---|
| File-length gate | `scripts/check-file-line-length.sh` counts `NF`; no test | counts physical lines; a test that fails on a 501-line file of 480 non-blank lines | present but measuring the wrong thing |
| Files within the rule | 26 over the physical limit | none | present and partial |
| `LongParameterList` baseline | 88 + 9 entries | 0, by restructuring | absent |
| Pass-through census | the vendored skill's script, run by hand | a classification in this PRD, and only the survivors left | present and partial |
| Script helpers | one shared library (`maestro-run.sh`), 48 duplicated function names elsewhere | one copy per helper, the census enforcing it | present and partial |
| Driver retirement census | none; basename greps mislead | a prefix-aware reader with a test | absent |

## Deviations

- The vendored pass-through script needs `uv run` and downloads `tree-sitter-language-pack`; it stays
  a census, never a commit-time gate, so no hook needs the network.
- `@Composable` functions keep no exemption from `LongParameterList`. `LongMethod` has one because a
  composable wires state and children by construction; a parameter list that long is a design fact,
  and the ADR records why the two rules differ.
- Test files are split even though `GAP-243` named only the UI files: the rule is about files, and a
  gate that exempts tests would be a second measure to explain.

## Open decisions

None. The four the plan left open (the measure, when it flips, the restructure shape, the
consolidation depth) are settled in the trade-off table above; the ADR T7 writes records the
parameter-list rule with the pilot's frame numbers, and may narrow it where a measurement disagrees.

## Surface

| Layer | Files |
|---|---|
| `ui/editor` | `CodeCellField.kt` (`CellPopups`), `FindTopBar.kt` (`SearchOptionsMenu`), `EditorScreen.kt` and the files they move to |
| `ui/explorer` | `ExplorerScreen.kt` (`EntryRow`) |
| app root | `WorkspaceDestinations.kt` |
| `data/space` | `StdioLanguageServer.kt`, `BaseSpaceKernelGateway.kt`, `BaseSpaceKernelDebugger.kt` |
| detekt | `app/detekt-baseline-debug.xml`, `…-debugUnitTest.xml`, `…-debugAndroidTest.xml`, `config/detekt/detekt.yml` |
| tests | the 20 over-limit test files; a test per gate script this item writes |
| scripts | `check-file-line-length.py` + `_test.py` (replacing the `.sh`), `read_script_duplication.py` + `_test.py` (T16), `read_flow_references.py` + `_test.py` (T19), the helper files the duplicates move into |
| hooks and docs | `.pre-commit-config.yaml`, `AGENTS.md` tooling table, one ADR per durable decision |

No `domain`, `data/fake` or `di` change beyond `AppContainer`'s own constructor: this item ships no
port and no app capability.

## Tasks

One unit each, one conventional commit each, one per session. Red → green → refactor wherever code
is written; a file split is a move, proven by the suite that already covers it.

- [x] T1 — this PRD. Commit `docs(ops)`.
- [x] T2 — the six `main` files split by responsibility, each ≤500 **physical** lines; new files
  named for what they hold (`SearchOptionsMenu.kt`, `EntryRow.kt`, `CellPopups.kt`, and the two the
  two large screens need). Proof: the `find` above prints nothing for `app/src/main`, and
  `devjob scripts/gradlew-jbr :app:testDebugUnitTest :app:assembleDebug` is green. Commit
  `refactor(app)`.
- [x] T3 — the six editor/notebook test files over the limit split (`EditorViewModelTest`,
  `NotebookDebuggerTest`, `CellHeadingsTest`, `EditorTestFixtures`, `CellOperationTest`,
  `NotebookBackStackTest`). Commit `refactor(test)`.
- [x] T4 — the seven shell/explorer/spaces test files split (`ExplorerScreenTest`,
  `ChatSidePanelTest`, `SearchSidePanelTest`, `MainAreaTabStripTest`, `SpacesHomeScreenTest`,
  `WorkspaceSearchViewModelTest`, `ExplorerViewModelTest`). Commit `refactor(test)`.
- [x] T5 — the seven `data/space` and spaces-viewmodel test files split (`SpaceServerTest`,
  `OkHttpKernelLifecycleTest`, `SpaceRuntimeTest`, `CatalogInstallsViewModelTest`,
  `SpacesViewModelTest`, `RealKernelGatewayTest`, `TerminalPaneViewModelTest`). Commit
  `refactor(test)`.
- [x] T6 — the gate measures physical lines: `scripts/check_file_line_length.py` with
  `scripts/check_file_line_length_test.py` red first (a file of 480 non-blank/501 physical lines
  fails; 500 physical passes), the `.sh` deleted, the hook entry and `AGENTS.md`'s tooling row
  updated, ruff and mypy covering the new file. Commit `chore(gate)`.
- [x] T7 — the parameter-list rule and its pilot: one cell-composable family restructured per the
  chosen shape, its recomposition cost measured on the tablet before and after (the launch/frame
  tools the repo already has), and the result written as an ADR. Commits `refactor(ui)` then
  `docs(adr)`.
  **Measured while T2 ran, and the premise it fixes:** detekt's effective
  `functionThreshold` here is **5** parameters, not 6 — `config/detekt/detekt.yml` sets none and the
  `2.0.0-alpha` default is 5, which the task's own run printed ("The current maximum allowed
  parameters are 5"). A restructure that lands on six parameters buys a smaller file and one new
  baseline entry, so the holder must fit five. The same run showed the second cost every one of
  T8–T13 pays: **a baseline entry is keyed `Rule:File:text`**, so a declaration that changes file
  loses its entry and the entry has to move with it — T2 re-keyed 17 and `grep -c
  LongParameterList` stayed 88. A batch is finished only when the count has gone *down*.
- [x] T8 — the cell composables' entries leave the baseline, in **four** batches: thirteen declarations over
  twelve files and sixty-seven test call sites in thirty instrumented classes is three times what T2–T5 moved,
  and each family needs its own answer from
  [ADR-0245](../adr/0245-a-composables-parameter-holder-holds-values-and-its-acts-stay-parameters.md).
  `CellHeader` and `CellOutputs` are already gone (the pilot), so T8 starts at **86** entries and ends at
  **73**: 86 → 84 → 81 → 75 → 73. Every batch deletes baseline lines and adds none, and every commit is
  `refactor(ui)`. The order follows the callers: T9 drains `EditorCell`, `EditorTopBar` and
  `EditorBottomBars`, so the two batches whose callers those are come last and T9 builds on their new shapes
  rather than re-doing the same lines.
  - [x] T8a — the cell-action surfaces: `CellActions`, `CellCustomActions`. One `@Immutable` holder of the
    five values both surfaces and both item builders already read (`cell`, `canPaste`, `selecting`, `count`,
    `inspection`), so the menu, the sheet and the accessibility context menu take one reading while each
    keeps its acts. 86 → 84.
  - [x] T8b — the gutter trio: `lineNumbers`, `GutterOverlay`, `GutterMetrics`. The three already share
    every input, and `rememberGutterMetrics` exists so "neither keeps its own copy"; one holder for what the
    gutter draws, read by all three. 84 → 81.
  - [x] T8c — the field family and its popups: `MarkdownCell`, `MarkdownCellBody`, `MarkdownCellField`,
    `RawCellField`, `CodeCellField`, `CellPopups`. The six settings scalars collapse to the `EditorSettings`
    the caller already holds, and what remains is the split ADR-0245 names; it depends on T8b's holder.
    81 → 75, in two batches: `CodeCellField` alone carries twenty-nine parameters, ten of them acts, and
    about twenty test call sites — three times what T8a and T8b each moved.
    - [x] T8c-i — the markdown field family: `MarkdownCell`, `MarkdownCellBody` and `MarkdownCellField`.
      What a markdown cell shows (its source, its rendered state, its heading's number), what its editor is
      told (`CellFieldReading`: the `EditorSettings` it draws with, the find bar's match, whether it is the
      cell being typed into, whether a command asked it for the caret) and the fold row it shares with a
      heading are three readings: the cell and its editor take the two holders, and the fold row leaves the
      cell for the frame that draws it — which is also what takes `MarkdownCellBody` away rather than
      shortening it. 81 → 78.
    - [x] T8c-ii — the raw and code fields and the popups: `RawCellField`, `CodeCellField`, `CellPopups`.
      The settings arrive as the `EditorSettings` the caller holds, the code field's marks and caret asks
      become one reading, and the ten acts a values-only holder cannot fold are settled against ADR-0245's
      own refusal by a measurement. 78 → 75, in three batches: `CodeCellField` alone carries twenty-nine
      parameters, nine of them acts, and twenty-one test call sites, and neither the acts question nor the
      settings a non-notebook caller means is answered by the same change as the popups'.
      - [x] T8c-ii-a — the popups: `CellPopups`. Twelve parameters, nine of them the values of the four
        cards it draws - the field's layout and gutter, the tapped finding, the completion list, the code
        a card was already answered for, the hover and the signature help - and three acts, which stay
        parameters. One `@Immutable` reading of what a field shows over its own text. 78 → 77. The one new
        assertion went to the pair nothing pinned: the finding's card names only the tapped line's findings
        while the same cell carries a hint on another line
        (`DiagnosticMarkTapTest.theCardNamesOnlyTheFindingsOnTheLineThatWasTapped`). The code a card was
        already answered for (`settled`) is **not** isolatable here: a non-focusable `Popup` never receives
        an outside press or a BACK (the finding `DiagnosticMarks.kt` records at its `focusable = true`), and
        accepting an offer re-asks nothing on the device - the applied frame of `completion-popup` shows no
        list. That guard keeps its behaviour and its own task waits for a way to observe it.
      - [x] T8c-ii-b — the raw field and the acts: `RawCellField` and the `CellFieldAsks` a values-only
        holder cannot be. Its nine parameters collapse to a reading plus the two acts on it, and the
        markdown field takes the same pair so the family has one shape; ADR-0245's refusal of a holder of
        acts is settled by a test that counts whether the field is skipped when its parent recomposes.
        77 → 76, one ADR. **The count is not writable from outside the field**: an argument that can
        count differs between the two compositions, which is what stops the skip, and
        `Modifier.composed` has no `equals`, so a fresh one forces the recomposition and a remembered
        one is never re-materialized. What decides the skip is the holder's equality, which
        `CellFieldAsksTest` pins (two of its three assertions fail against a `class`), and the compose
        compiler prints both fields `restartable skippable` with `stable asks: CellFieldAsks` -
        [ADR-0246](../adr/0246-a-fields-acts-travel-as-one-holder-the-caller-already-owns.md) records
        both, and leaves the frame measurement to T8c-ii-c. 77 → 76.
      - [x] T8c-ii-c — the code field: `CodeCellField`. Twenty-nine parameters - twenty values and nine
        acts - over four call sites in `main` and nineteen in `androidTest` plus one in a KDoc: the values
        became one `CodeFieldReading` (the six settings inside the `EditorSettings` the caller already holds,
        the five code-only readings a markdown or raw field has no answer for), the acts the same
        `CellFieldAsks` grown to nine - the seven only a code field has, each defaulted to one no-op value -
        and the field sits at `(state, asks, modifier, fieldModifier, reading)`. 76 → 75, no entry added and
        none re-keyed, and the compose compiler prints it `restartable skippable` with `stable asks` and
        `stable reading`. The acts' frame cost is
        [ADR-0246](../adr/0246-a-fields-acts-travel-as-one-holder-the-caller-already-owns.md)'s amendment:
        seven cycles a side on `SM-X216B` put every delta inside the spread, so nine acts cost no frame.
        `EditorCell` is the first caller in `main` whose asks are bound per cell, so it remembers the holder;
        `FileEditorScreen` remembers its layout act for the same reason; the spaces dialog's empty
        `InputTransformation` became one named value so its reading compares equal. The three non-notebook
        callers kept every setting they ignored before - the file editor still honours only `codeWrapEnabled`,
        since this item ships no capability. The one assertion added pins the seven acts: two holders built
        from the same nine references are one value, and a holder nobody configured is not that value.
  - [x] T8d — the notebook chrome: `NotebookBar`, `NotebookActionsMenu`. Both are the act-heavy shapes a
    values-only holder cannot solve, so the acts join the object that already owns them -
    `NotebookKernelCommands` for the first, and a commands object built the way `notebookKernelCommands`
    already is for the second. 75 → 73.
- [x] T9 — the editor and find entries leave, in **seven** batches: thirteen declarations over 212
  parameters and twenty-four instrumented call sites is three times what T8 moved in four, and
  `EditorCell` alone (42 parameters) is larger than any two of T8's declarations together. Leaves
  first, so no file's signature is reshaped twice: the find family, then the bars that call it, then
  the cell, its list and its screen. Every batch deletes baseline lines and adds none, so the count
  goes down and is never merely re-keyed. Commit `refactor(ui)` for each.
  - [x] T9a — the find and selection surfaces: `FindTopBar` (14), `SearchReplaceRow` (8),
    `SearchOptionsMenu` (7), `SelectionTopBar` (8). The bar's eleven acts are one `SearchAsks`, the
    options menu's five its own `SearchOptionAsks` - a child that reads five of eleven must not be
    handed the other six - the shell's replace row its `SearchReplaceAsks`, and the selection bar's
    five its `SelectionAsks`. No reading holder is needed where the remaining values already fit:
    two values plus one asks value is three, four plus one is five. 73 → 69.
  - [x] T9b — the notebook's top bars: `EditorTopBar` (22), `EditorTopBars` (9), and `DocumentTopBar`
    (10) **deleted rather than held**: its own doc says it exists only to keep the branch above it
    readable, and that branch can carry what it built. One `DocumentBarReading` for the values and
    one `DocumentBarActs` for the twelve acts, built where `EditorTopBars` already holds the
    `viewModel` that owns them. 69 → 66.
  - [x] T9c — the bottom bar: `EditorBottomBars` (7), whose four values are one `EditorBottomReading`
    and whose two acts stay parameters. 66 → 65.
  - [x] T9d — the cell: `EditorCell` (42), one reading of one cell (carrying the `CellHeaderState`
    and `CellOutputsState` it builds today) plus one `EditorCellAsks`, and the acts it already
    binds per cell stay bound where they are. **This is the measurement ADR-0245 asks for**: a
    holder whose parent recomposes per keystroke, before and after, seven cycles a side on
    `SM-X216B`. 65 → 64. The reading nests the two states whole beside the seventeen values of its
    own, and the asks take the cell id as an argument, so one value serves the whole list and each
    cell binds its own id where it already binds its language asks. The list remembers the one act
    it builds on the spot - the gutter's long-press, which writes its own dialog state - so the
    value compares equal across its recompositions. The seven-cycle pair's medians leave every
    delta inside the side's own spread, so the holders cost no frame and buy none
    ([ADR-0246](../adr/0246-a-fields-acts-travel-as-one-holder-the-caller-already-owns.md)).
  - [x] T9e — the list: `EditorContent` (26), a reading of what the list draws plus the
    `EditorCellAsks` it hands each cell. 64 → 63. The seven values are `EditorContentReading` and
    eighteen acts are `EditorContentAsks`, the cell asks **inside** it rather than beside it: the
    five are one surface's asks, and a fourth argument for one question is the trade ADR-0245
    refuses. One cell act no screen can wire - the gutter's long-press opens the dialog the list
    holds the state of - so it defaults to one value and the list replaces it inside a `remember`
    keyed on the holder it came from. The wiring is `editorContentAsks`, beside the holder, because
    `EditorScreen` stood at 496 of 500 physical lines: it is 483 now and `EditorContent.kt` 403.
  - [x] T9f — the screen: `EditorScreen` (38), whose parameters are its dependency set rather than
    one reading, so it takes one setup value built where `WorkspaceDestinations` already holds every
    piece. 63 → 62. **Two values, not one**: the 27 dependencies as `EditorScreenSetup`, whose
    `editorViewModel()` is the one place the 21-member constructor is named, and the nine acts as
    `EditorScreenAsks`, because the destination binds five of them on the spot and one of those -
    `saveTabAs` - is a fresh lambda the strip hands it at every recomposition, so a combined holder
    would make the 27 equal values unequal at every one of them. The screen is
    `(setup, asks, modifier, viewModel)`: the compiler prints both holders `stable` and the screen
    `restartable skippable`, and the skip is not taken while the destination rebuilds the asks -
    [ADR-0241](../adr/0241-a-screens-dependency-set-travels-as-one-value-its-destination-builds.md).
  - [x] T9g — the file editor and the import effect: `FileEditorScreen` (15) takes the same shape,
    `ImportedNotebookEffect` (6) one landing value. 62 → 60. `FileEditorScreen` is
    `(setup, asks, modifier, viewModel)` and 382 → 329 physical lines; the effect takes one
    `NotebookLanding` whose `land()` is the act, because an effect has no skip to lose and its one
    observable is the `LaunchedEffect` key. Both `main` call sites and seven instrumented ones moved,
    two baseline lines deleted and none added, no entry re-keyed
    ([ADR-0241](../adr/0241-a-screens-dependency-set-travels-as-one-value-its-destination-builds.md)).
- [x] T10 — the panels leave, in **ten** batches: thirty-one declarations over 60 → 29. Leaves
  first, so no file's signature is reshaped twice: the running panel and its rows, the side-panel
  contents and chrome, the main-area tabs, the settings and dialogs, spaces, the console and its
  links, the terminal, the explorer, and finally the shell that composes them and the navigation
  above it. Every batch deletes baseline lines and adds none. Commit `refactor(ui)` for each.
  - [x] T10a — the running panel: `RunningRow` (7), `RunningSection` (8), `RunningSidePanel` (12).
    One reading for each row and section, and one setup/asks pair for the panel whose view model is
    built from the two ports it takes. 60 → 57.
  - [x] T10b — the side-panel contents: `DebuggerControlBar` (8), `TableOfContentsPanel` (6),
    `EnvironmentsSidePanel` (7). 57 → 54. The bar's six acts travel as `DebuggerControlAsks`,
    remembered in `DebuggerBottomBar` on the view model, the toggle and the pane count; the
    table of contents takes a `TableOfContentsReading` plus `TableOfContentsAsks`, its asks
    remembered in `NotebookActionsMenu`; the environments panel takes an
    `EnvironmentsSidePanelSetup` whose `environmentsPanelViewModel()` builds the five-port view
    model.
  - [x] T10c — the side-panel chrome: `MoreRail` (7), `SidePanelBar` (8), `SidePanelRail` (7).
    54 → 51. The rail takes a `SidePanelRailReading` and `SidePanelRailAsks`, the bar a
    `SidePanelBarReading` and `SidePanelBarAsks`, and the modal rail a `MoreRailReading` and
    `MoreRailAsks` with the bar's launcher act left out - the rail never opens the launcher, and a
    child handed five of four is the trade ADR-0245 refuses. The `WideNavigationRailState` stays a
    parameter because it is a state object the caller mutates in place, which a holder of values
    must not promise. The bar builds the rail's pair from its own two holders, so the values
    compare equal across the bar's recompositions.
  - [x] T10d — the main-area tabs: `MainAreaTab` (20), `MainAreaTabStrip` (16),
    `TabbedDocumentPane` (15). 51 → 48.
  - [x] T10e — settings and the kernel picker: `SettingsStepperRow` (9), `SettingsScreen` (7),
    `KernelPickerDialog` (6). 48 → 45.
  - [x] T10f — spaces: `SpaceSettingsDialog` (13), `SpacesHomeScreen` (14). 45 → 43.
  - [x] T10g — the console and its links: `WorkspaceLinksFollowed` (7), `ConsoleInputRow` (10),
    `ConsoleScaffold` (6), `ConsoleScreen` (7). 43 → 39. The link's three acts travel as
    `WorkspaceLinkAsks`, whose heading act defaults to a miss for a Console; the screen's collaborators
    as `ConsoleScreenSetup`, built by the destination; the row's reading as `ConsoleInputReading` and its
    four acts as `ConsoleInputAsks`.
  - [x] T10h — the terminal: `drawRun` (6), `TerminalCanvas` (6), `TerminalSelectionHandles` (7),
    `TerminalExtraKeysRow` (7), `TerminalPaneScreen` (8). 39 → 34. The canvas's top row and selection
    travel as `TerminalCanvasReading`; the handles' five values as `SelectionHandlesReading`, their two
    acts staying parameters; the row's four acts as `TerminalExtraKeysAsks`; the screen's collaborators as
    `TerminalPaneScreenSetup`, whose `terminalPaneViewModel` is the one place the view model is built.
    `drawRun` takes its style from the `Run` it draws, so it lost its parameter rather than gaining a holder.
  - [x] T10i — the browser: `EntryRow` (6), `ExplorerScreen` (17). 34 → 32. Both were re-keyed by
    T2's split of `ExplorerScreen.kt`; they are the shell's own screen and the row it draws. The screen
    takes `ExplorerScreenSetup` (its seven collaborators, and the two view models it builds),
    `ExplorerScreenAsks` (the acts the shell's panel binds), and the two live values
    `openDocumentPath` and `browseRequest`; the row takes `EntryRowAsks`, whose acts take the entry.
  - [x] T10j — the shell and navigation: `ShellSidePane` (28), `SaveBeforeCloseGate` (6),
    `MainNavigation` (9). 32 → 29. `ShellSidePane` takes `ShellSidePaneSetup` (its fourteen readings)
    and `ShellSidePaneAsks` (its fourteen acts), and `PanelSources` is deleted rather than kept beside
    them. `SaveBeforeCloseGate` takes `SaveBeforeCloseReading` (the three values it reads). `MainNavigation`
    takes an `ImportRequest` (the VIEW intent, its ack and its snackbar, which `NotebookLanding` now
    reads as one value) and a `DocumentSeams` (the four remembered document holders).
- [x] T11 — the non-composable constructors leave, in **three** batches: eleven declarations over
  3 layers. Each batch removes its own baseline entries. Commit `refactor(domain)`.
  - [x] T11a — the data and terminal constructors: `JupyterServerLauncher`, `jupyterServerArgs`,
    `jupyterServerProcess`, `SessionSocket`, `TerminalEmulator`. The launch arguments become the
    `JupyterServerLaunch` value both process and command line read; the launcher's sources,
    timeouts and log retention become their own values; `SessionSocket` takes a `SessionConnection`
    owning readiness and end; `TerminalEmulator` takes `TerminalDimensions`.
  - [x] T11b — the composition root: `AppContainer`, `containerFor`, `EnteredSpacePorts`, grouped by
    lifecycle without changing who builds what.
  - [x] T11c — the ViewModels: `EditorViewModel`, `FileEditorViewModel`, `LauncherViewModel`, taking
    the owner values `AppContainer` already holds.
- [x] T12 — the value and data classes leave, in **four** batches: eighteen declarations over
  four layers, so each batch removes its own baseline entries and no entry is re-keyed. Commit
  `refactor(domain)` for each.
  - [x] T12i — terminal grid geometry: `GridSelection.textIn`, `TerminalGrid.blockSet`, `blockCopy`,
    `resize`, `selectedText`. A rectangle and a text span beside `GridCursor`, and one resize value
    for dimensions, capacity, cursor and fill style. 18 → 13.
  - [x] T12ii — data-space infrastructure: `SpaceServer`, `SpaceKernelSpec.installEnvironment`,
    `JupyterMessage.request`. 13 → 10.
  - [x] T12iii — save conflicts: `FileSaveConflict`, `NotebookSaveConflict`. 10 → 8.
  - [x] T12iv — notebook runtime: `NotebookDocument`, `NotebookExecution`, `NotebookExecutions.retain`,
    `NotebookKernel`, `NotebookKernelSession`, `NotebookKernelPicker`, `NotebookAsks`,
    `NotebookCellRuns`. 8 → 0. If this batch is still too large, split it once more into
    document/retention and kernel/session/asks/runs before writing code.
- [x] T12b — the two **test** baselines' nine entries leave: `EditorTestFixtures.loadedEditor`,
  `GradleLibraryLicencesTest.pom`, `LauncherViewModelTest.viewModel`,
  `NotebookExecutionAdoptionTest.reopenedEditor`, `PlainTextInputTest.selection` and
  `ScriptedLanguageServer` in the unit baseline; `DiagnosticMarkTapTest.setContent`,
  `FindTopBarTest.bar` and `LspSurfaceProbeTest.request` in the instrumented one. The Outcome's
  "no `LongParameterList` in the baseline" names all three files, and T9-T12 only ever mapped the
  debug baseline's 73 - this task is where the other nine are paid. `FindTopBarTest.bar` is the
  shape the rest copy: it takes the reading plus the one `SearchAsks` value instead of the eleven
  acts, so the helper stops being a second copy of the wiring it stands in for. Commit
  `refactor(test)`.
- [x] T13 — the pass-through table lands: `by` delegation where the target is a field implementing
  the port, inlining where it is a value, a doc line on each surviving router, and the census's
  remaining rows all classified. Commit `refactor(app)`.
- [x] T14 — the duplication census: `scripts/read_script_duplication.py` + `_test.py`, naming
  duplicated shell function bodies per file with the 48 measured now. Measurement only. Commit
  `chore(scripts)`.
- [x] T15 — the device and reporting helpers move into one shared file each, every driver sourcing
  it, proven by running the drivers that used the copies. Split into three pieces because the
  helpers cover three unrelated jobs:
  - [x] T15a — the reporting helpers move into `scripts/reporting-helpers.sh`: `fail`, `record`, and
    the command-output form of `capture`, every matching copy removed and its driver sourcing the
    shared file. The screenshot and state-snapshot forms of `capture` stay for T15c. Commit
    `refactor(scripts)`.
  - [x] T15b — the device-read helpers move into `scripts/device-reads.sh`: `adb_shell`, `app_pid`,
    `in_app`, `on_disk`, `read_on_disk`, `read_ws`, every matching copy removed and its driver
    sourcing the shared file. Commit `refactor(scripts)`.
  - [x] T15c — the screen-evidence helpers move into `scripts/device-evidence.sh`: `dump_hierarchy`,
    and the screenshot and state-snapshot forms of `capture` under explicit names so unrelated
    operations stop sharing one name. Commit `refactor(scripts)`.
- [x] T16 — the device-state helpers move the same way (`rotate_to`, `restore_rotation`,
  `restore_device`, `cold_start`, `key`, `expect_line`), with each driver's trap still restoring
  what it read. Commit `refactor(scripts)`.
- [x] T17 — the flow-running and server helpers move the same way (`run_part`, `saved_run`,
  `run_in_theme`, `servers`, `servers_under`, `server_pids`, `server_info`, `expect_servers`,
  `in_thesis`, `saved_run`). Commit `refactor(scripts)`.
- [x] T18 — `scripts/read_flow_references.py` + `_test.py`: the prefix-aware census that names every
  flow no driver runs and every driver no tracked file names, with the `-partN` case as a fixture.
  The Bash resolver lives in `scripts/flow_reference_shell.py`, so each module stays under the
  file limit. Measured on this tree: 927 flows, 25 no driver runs; 494 drivers, 143 no tracked file
  names them. Commit `chore(scripts)`.
- [x] T19 — the drivers and flows T18 names are retired in batches, each batch's commit body naming
  the surviving flow that covers the same screen. Commit `chore(scripts)`.
  - [x] T19a — terminal and console: the drivers named `terminal-*`, `console-*`,
    `standalone-console` and `shell-escapes`, and the orphan flows they own. A candidate survives
    when no other flow asserts the same screen and device class. Retired `terminal-ctrl-c` (both
    halves covered by `terminal-extra-keys-tablet`), `terminal-reach` (its flow still runs at both
    widths in `settings-from-more`) and `terminal-screen` (`terminal-tablet` is its stronger
    tablet gate). Every other candidate covers a distinct terminal or console behaviour.
  - [x] T19b — editor, notebook, language and search: the candidates for cells, headings, find,
    search, symbols, diagnostics, completion, formatting, tabs, text files and virtual documents.
  - [x] T19c — spaces, explorer, settings, launcher and kernel: the candidates for Space lifecycle,
    configuration, environment panels, explorer, settings, recents, launcher and kernel pickers.
    Retired only the duplicated gates: `settings-screen`'s driver (its flow still runs at two
    panes in `settings-from-more`), `row-menu-renames-and-deletes.yaml` (`explorer-rename`
    and `explorer-delete` cover the same row-menu rename and delete), `rename-unchanged-dismisses.yaml`
    (`explorer-rename` drives the same dialog; the unchanged arm is `RenameFileDialogTest`'s) and
    `home-empty-state.yaml` (`recents-records-what-was-opened` and `new-python-file` open on the same
    reset workspace and assert its empty Recents and Files). The remaining candidates cover distinct
    behaviour, widths or device classes, and the six other named flows (`open-settings`,
    `leave-a-space-from-here`, `open-new-terminal`, `open-terminal-if-needed`, `close-gate-back` and
    `reveal-leading-tabs`) stay: flows call them with `runFlow`.
  - [x] T19d — debugger, developer demos and remaining infrastructure: the debugger candidates and
    the demo, device, proot, Docker and GNU bridge drivers left after T19a–T19c. Retired
    `debugger-variables-panel` (`debugger-step-continue` already asserts the wide-window panel and
    its `<module> — line 2` / `x: int = 41` values; `debugger-stop` owns the two breakpoint flows),
    `contributed-panels-from-more` (all three parts are in `contributed-panels-demo`, which adds
    the turn and the relaunch) and `state-write-demo` (`state-write-settings` and
    `state-write-space` cover its store and Space writes). The remaining candidates cover distinct
    debugger behaviours, whole-demo sequences, device classes or host reads and stay.
- [ ] T20 — the censuses re-run, `GAP-243` gains its "Repaired" paragraph with these numbers,
  `scripts/run-all-flows.sh` green on the tablet, the backlog row flipped to `shipped`, this PRD
  deleted. Commit `docs` then `chore(backlog)`.

## Out of scope

- Anything a user sees: a de-bloat of a *screen* is `JD-147`–`JD-150`, and `AUD-018` owns the design
  system's own measurements.
- `scripts/autopilot/` and `tools/rootfs/`: their line counts are the loop's and the image's, and a
  consolidation there is `OPS` work of its own with its own suite.
- The `.maestro` fixtures under `scripts/testdata/`: they are recorded frames a test asserts on, not
  duplication.
- Raising any detekt threshold or adding any `ignoreAnnotated` entry: the baseline drains by
  restructuring, and a suppression is the one answer this item refuses.
