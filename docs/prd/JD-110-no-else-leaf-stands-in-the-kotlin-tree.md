# JD-110 — No `else` leaf stands in the Kotlin tree

Milestone: `M13` · State: in-progress · Depends on: — · Closes: `GAP-214`

## Outcome

The `NoElse` census reports zero findings with every baseline set aside, so a new `else` or
`else ->` fails the commit gate instead of landing in a baseline.

## Demo

The item changes no screen, so the item's own demo is its measurement plus a smoke run that proves
the app still works; it runs on **`SM-X216B`** because it opens a Space and runs a cell, and an
x86_64 emulator would echo the cell's source back (`FakeKernelGateway`).

1. On the host: `scripts/read_no_else_census.py` reads the per-compilation detekt reports and prints
   `0` for every module and source set, and `0` for `NoElse:` ids across the eleven baselines.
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
| `jupyterlab` | ADJACENT | `switch-exhaustiveness-check: error` in its ESLint config | The constructive half only: an exhaustive `switch` needs no `default` |
| `vscode` | ABSENT | `naming-convention` limited to PascalCase classes | No control-flow rule |
| `vscode-jupyter` | ABSENT | prettier + `@typescript-eslint` defaults | No control-flow rule |
| `intellij-community` | ABSENT | `.editorconfig` + fatal-errors-only Qodana profile | Uses `else` pervasively |
| `termux-app` | ABSENT | `.editorconfig` + Android lint defaults | No control-flow rule |
| `winlator` | ABSENT | no lint configuration | No workflows, no lint |
| `jediterm` | ABSENT | `ij_any_else_on_new_line` places the `else` | Placement, not a ban |
| the shipped rootfs | n/a | a Python artifact the gates watch | Not a watcher (`AUD-011`) |

**Count:** 0 of 7 ban `else`; 1 of 7 (`jupyterlab`) enforces the exhaustive-subject half. Adoption is
this repository's own stated style (`AGENTS.md`, code style: "early returns over nested ifs", "max 2
levels of indentation"), so the task is repair, not a port.

## Implementation inventory

The tree already carries everything this item needs; the inventory is ours.

| Concern | File |
|---|---|
| The predicate, one finding per `else` keyword and per `else ->` entry | `detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoElse.kt` |
| What counts and what does not, pinned as Kotlin | `detekt-rules/src/test/resources/cases/ElseBranches.kt` |
| Activation | `config/detekt/detekt.yml` (`jupydroid.NoElse.active: true`) |
| The ratchet, one per compilation | `app/detekt-baseline-{debug,debugUnitTest,debugAndroidTest}.xml`, `extension-api/…`, `extensions/{git,ai}/…`, `detekt-rules/…` |
| The census recipe | [`../research/parity-ledger.md`](../research/parity-ledger.md) §Object calisthenics |
| The gate that runs it | `:app:detektDebug`, `:app:detektDebugUnitTest`, `:app:detektDebugAndroidTest` and the per-compilation siblings (`AGENTS.md`, tooling) |

## Trade-offs and what we adopt

The repair vocabulary is [ADR-0187](../adr/0187-an-else-is-removed-by-making-the-branch-the-only-path.md);
one row per decision:

| Axis | Options seen | Trade-off | Our choice, and why |
|---|---|---|---|
| Sealed/enum `when` with `else ->` | drop the arm (`jupyterlab`'s exhaustive check) vs keep a catch-all | Dropping makes a new variant a compile error; keeping it hides the variant | Drop it — the compiler is the reviewer |
| Statement-position `else` | invert the condition vs guard clause + early return | Inverting swaps which branch is indented; a guard fills the happy path flat | Guard clause |
| `else if` chain | `when` on the predicates vs one guard per condition | A `when {}` still needs `else`, moving the finding | One `if (…) return …` per condition, result unwrapped |
| Expression-position `else` | `?:`/`takeIf` vs statement + early return | `takeIf` evaluates its receiver eagerly, which can reorder side effects | `?:`/`takeIf` where evaluation order is unchanged; otherwise a block-bodied helper with per-arm `return` |
| Open-subject `when` (`String`, `Int`, subject-less) | `else ->` → `else if` vs restructure | A keyword swap just moves the finding onto the `if` | Compute an exhaustive subject or return per arm; never a keyword swap |
| Ordering | by rule class across the tree vs by area | A class-wide commit touches hundreds of files and cannot be reviewed | Area slices, sealed/enum arms first (small and compiler-proved) |

## Gap analysis — what we already have vs the references

| Concern | Ours today | Best reference | Gap |
|---|---|---|---|
| The predicate | `NoElse.kt` + `ElseBranches.kt` | `jupyterlab`'s adjacent exhaustive check | present and complete |
| The rule in the gate | active in `config/detekt/detekt.yml`, per-compilation tasks | — | present and complete |
| The debt | 684 leaves in `app/src/main`, 58 in `app/src/test`, ≈ 40 in `app/src/androidTest`, 36 in `extensions/ai`, 3 in `extensions/git`, 2 in `extension-api` | — | present and **suppressed by baselines**: 524 unique `NoElse` ids today |
| The census | a recipe in the parity ledger | — | manual; this item gives it a tested command |

The debt by area in `app/src/main` (detekt reports, 2026-12-01): `ui/editor` 232, `ui/*` other 138,
`terminal` 120, `data` 80, `domain` 43, `syntax`+`glob`+`html`+`markdown`+`richtext`+`theme`+`import`
56, root files 15.

## Deviations

- **No reference port.** None of the seven enforces a no-`else` rule, so there is nothing to copy;
  the shapes are fixed by [ADR-0187](../adr/0187-an-else-is-removed-by-making-the-branch-the-only-path.md).
- **The exact census predicate** includes the `else` of a Kotlin expression `if` (Kotlin's ternary),
  which is idiomatic elsewhere. Removing it is this repository's rule, not a Kotlin-wide one; the
  repair must read no worse, which is why the expression forms above are named.

## Open decisions

All settled before the work began:

- **Granularity** — one commit per area slice, ~40–60 leaves each; a slice too large for one session
  is split in `tasks` below before code.
- **Census tooling** — a tested `scripts/read_no_else_census.py` reads the detekt XML reports, so
  every commit body quotes the same command's output.
- **The repair shapes** — [ADR-0187](../adr/0187-an-else-is-removed-by-making-the-branch-the-only-path.md).
- **Device evidence** — one targeted flow per user-facing slice; unit-only slices run the smoke flow
  of their closest surface; the Demo above closes the item.
- **Ordering** — compiler-proved arms first, then `src/main` by area, tests last.

## Surface

| Layer | Files |
|---|---|
| `detekt-rules` | `NoElse.kt`, `ElseBranches.kt` (unchanged; the predicate is the oracle) |
| `config/` | `config/detekt/detekt.yml` (unchanged) |
| baselines | 11 × `*/detekt-baseline-<compilation>.xml` — only `NoElse:` ids are removed |
| `scripts/` | new `read_no_else_census.py` + `read_no_else_census_test.py` |
| domain / data / ui / terminal / syntax | every remaining `else` site, by area |
| `.maestro/` flow | `run-cell-real-kernel.yaml` plus the terminal flow the terminal slices touch |
| unit tests | the existing suite is the oracle; a site with no coverage gets a characterization test first |
| instrumented tests | unchanged; `compileDebugAndroidTestKotlin` stays in the gate |

## Tasks

One TDD unit each (red → green → refactor), one conventional commit each. Each task deletes only the
`NoElse:` ids of the files it fixed, so the ratchet tightens as the work lands.

- [x] T1 — Write this PRD and [ADR-0187](../adr/0187-an-else-is-removed-by-making-the-branch-the-only-path.md); the census recipe is the ledger's.
- [x] T2 — `scripts/read_no_else_census.py` + test: counts per module, source set and kind, and
  reports the `NoElse:` ids left in the baselines.
- [x] T3 — Sealed/enum `when` arms whose `else ->` is provable by the compiler: `CellAction`,
  `CellOutput`, `CellKind`, `EscapeState`, `NotebookChordIntent`, `LauncherCommand`, `KernelChoice`,
  `CompiledQuery`, kotlinx `JsonElement`.
- [x] T4 — `app/domain`.
- [x] T5 — `app/syntax`, `glob`, `html`, `markdown`, `richtext`, `theme`, `import`.
- [x] T6 — `app/data/space`.
- [x] T7 — `app/data` remainder (disk, fake, http, crash, asset, packagemanager).
- [x] T8 — `app/ui/editor` cell model and editing: `CellEdits`, `NotebookCellEdits`, `CellOperation`,
  `CellSelection`, `CellRangeSelection`, `NotebookCellSelection`, `CellRestructure`, `CellHeadings`,
  `CellHeadingCursor`, `CellFolds`, `CellSplit`, `CellUndo`, `MarkdownEditing`, `PythonTypingRules`.
- [x] T9 — `app/ui/editor` search, find, TOC, virtual document, and the heading fold control
  (`HeadingCollapser`).
- [x] T10 — `app/ui/editor` rendering, output, diagnostics, and the cell renderer (`EditorCell`).
- [x] T11 — `app/ui/editor` cell actions and their menus: `CellActionItems`, `CellActionPresentation`,
  `CellActions`, `CellCustomActions`, `CellInspectItems`, `EditorCellActions`, `NotebookActionsMenu`,
  `NotebookAsks`, `SelectionTopBar`.
- [x] T11b — `app/ui/editor` execution, kernel and debugger: `CellExecution`, `CellExecutions`,
  `CellRunRange`, `NotebookCellRuns`, `DebuggerPanel`, `KernelIndicator`, `KernelStatus`,
  `KernelPickerDialog`, `NotebookKernel`, `NotebookKernelPicker`, `EditorBottomBar`, `EditorBottomBars`.
- [x] T11c — `app/ui/editor` completions, signature help, keymap, export, rename and save conflict:
  `CellCompletions`, `CellSignatureHelp`, `CompletionQuery`, `CompletionPopupPosition`,
  `NotebookCompletion`, `SignatureHelpQuery`, `NotebookKeymap`, `EditorNotebookKeys`, `NotebookExport`,
  `NotebookRename`, `NotebookSaveConflict`, `RenameSymbolDialog`, `SymbolRow`, `GutterPress`,
  `SheetStatusBarFollowsTheme`, `NotebookCollapsibleRegion`.
- [x] T11d — `app/ui/editor` screen wiring and reveal: `EditorContent`, `EditorScreen`, `EditorTopBars`,
  `EditorModalBacks`, `EditorUiState`, `EditorViewModel`, `CellReveal`.
- [x] T12 — `app/ui` shell, launcher, file editor, root `ui` files.
- [x] T13 — `app/ui` terminal and settings.
- [x] T14 — `app/ui` spaces, explorer, environments, console.
- [x] T15a — `app/terminal` escape, dispatch and OSC: `EscapeParser`, `EscapeParameters`,
  `EscapeDispatch`, `OperatingSystemCommand`, `DeviceControlString`, `ModeSwitching`,
  `TerminalReporting`, `TerminalEmulator`, `CursorAddressing`.
- [x] T15b — `app/terminal` rendition and colours: `GraphicRendition`, `SgrText`, `ColorCommands`,
  `TerminalColors`, `CharacterWidth`, `CharacterPlacement`, `LineDrawingCharset`,
  `RectangularAttributes`, `TerminalCursor`.
- [x] T16 — `app/terminal` grid, rows, selection, encoding.
- [x] T17a — `app` root files, `extension-api`, `extensions/git`: 20 leaves in eleven files, each
  pinned by a JVM or instrumented test.
- [x] T17b — `extensions/ai`: the 29 leaves the census reported, in seventeen files, from the domain
  stores through the chat panel.
- [ ] T18 — `app/src/test`.
- [ ] T19 — `app/src/androidTest` and `extensions/ai/src/test`.
- [ ] T20 — Close: no `NoElse:` id remains in any baseline, the census is zero, the Demo runs.

## Out of scope

- `JD-111`, `JD-112`, `JD-113` — the other three calisthenics rules; each is its own item.
- A new detekt rule or a change to `NoElse`'s predicate; the rule and its fixture are the oracle.
- Removing fields, renaming APIs or changing user-visible behavior; conversions stay
  behavior-preserving.
