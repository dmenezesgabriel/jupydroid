# ADR-0239 — A composable's parameter holder holds values, and its acts stay parameters

Status: accepted
Date: 2026-12-13

## Context

The working agreement caps a function at a parameter count detekt enforces — **5** at the version
this tree pins (`2.0.0-alpha`, whose default the tree does not override; `config/detekt/detekt.yml`
sets no `LongParameterList` block) — and `app/detekt-baseline-debug.xml` carries **88**
`LongParameterList` entries, **57** of them on `@Composable` functions. The count is a fact about the
cell family more than about the app: `EditorCell` takes 35, `CodeCellField` 21, `MarkdownCell` 15,
`CellHeader` 10, `MarkdownCellField` 10, `RawCellField` 9, `CellOutputs` 7.

Two answers are possible for each of them, and they are not interchangeable:

- **A parameter holder** — one argument carrying the values the composable reads. It removes the
  signature without adding a composable, but it is a value allocated at the call site, and Compose
  decides whether to skip a composable by comparing its arguments. A holder built inline and
  comparing unequal on every call would make every recomposition of the parent a recomposition of
  the child — precisely the frame-path cost [ADR-0197](0197-a-notebook-draws-its-viewport-and-renders-each-output-once.md)
  and [ADR-0234](0234-a-launchs-disk-work-leaves-the-frame-path.md) paid down.
- **A split** — move part of what the composable draws into a child of its own. It adds no type to
  pass around, but it pushes the callbacks down a level and does not reduce what the caller knows.

What decides between them is not taste: a composable's parameters are either one reading of one
thing plus the acts on it — which is a holder — or several unrelated concerns that happened to land
in one function, which is a split. The field family is the second kind: `CodeCellField` takes the
six `EditorSettings` scalars *and* the language asks *and* the gutter's breakpoints and diagnostics
*and* the caret ask, four unrelated readings in one signature.

## Decision drivers

- The rule the working agreement states has to hold on the tree without a suppression, a raised
  threshold or an `ignoreAnnotated` entry — the baseline drains by restructuring.
- A holder must not cost a frame. Whatever shape the rule picks, the numbers on the device decide it.
- One shape, not a per-composable judgement: a team that has to re-derive "holder or split" at each
  signature will apply both, and the two will drift.
- A holder that hides nothing is a wrapper by another name, and this item deletes wrappers elsewhere
  (`principle-modules-should-be-deep`).

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave the baseline as it is | no churn | the agreement states a rule the tree does not meet, and the count is a debt nobody pays |
| Raise `functionThreshold` / add `ignoreAnnotated("Composable")` | cheapest | the refusal the item's own scope states; a suppression is the one answer this item refuses |
| Split every over-threshold composable | no new type; skipping untouched | pushes every callback one level down and leaves the caller knowing as much; for `CellHeader` the six readings *are* one thing |
| Holder carrying values **and** the acts | one argument; shortest signature | the acts are lambdas: built inline they are fresh instances at every call, so the holder compares unequal and the child recomposes every time its parent does |
| Holder of values, acts as parameters | one argument for the reading; the acts are memoized where Compose already memoizes lambdas | the signature does not collapse to one argument; it collapses to one plus one per act |

## Decision

A composable over the threshold takes **one `@Immutable` holder of the values it reads**, and **its
acts stay parameters**. The holder is a data class over values only — domain values, `Boolean`s,
`List`s of immutable values — so two readings built at different times compare equal and Compose
skips the child.

`CellHeader` and `CellOutputs` are the pilot: `CellHeaderState` carries the cell, its execution
count, its execution, `canPaste`, its mark and whether inspection is offered, and `CellHeader` keeps
its four acts; `CellOutputsState` carries the outputs, the two folds, the search highlights and the
input request, and `CellOutputs` keeps its two. Both holders live in files named after them, because
a file's single non-private class is what `MatchingDeclarationName` expects to be the file's name.

**Where the parameters are not one reading of one thing, the split wins**, and the field family is
that case: `EditorSettings` already owns the six settings scalars (`lineNumbersShown`,
`codeFontSizeSp`, `codeWrapEnabled`, `completionEnabled`, `autoClosingBrackets`, `indentUnit`), so
those six collapse to the object the caller already holds — and what remains in `CodeCellField` (the
language asks, the gutter's data, the caret ask) is three separate readings, which is why that
composable's entry waits for a split rather than a holder. That work is the item's next tasks; this
ADR fixes the rule they apply.

## Consequences

**What the holder costs on the frame path**, measured on `SM-X216B` with
`scripts/footprint-edits-ab.sh`: the two builds installed interleaved cycle by cycle, seven cycles a
side, so a battery warming or an `f2fs` tidying cannot be read as a difference. Medians, and the
`dumpsys gfxinfo` reading the platform prints rather than one computed here:

| State | Side | frames | janky % | p50 ms | p90 ms | p99 ms | CPU ms |
|---|---|---|---|---|---|---|---|
| `02-scroll` | before | 415 | 1.23 | 7 | 9 | 17 | 3,180 |
| `02-scroll` | after | 424 | 1.47 | 8 | 9 | 18 | 3,160 |
| `03-edit-image` | before | 21 | 19.05 | 8 | 23 | 38 | 220 |
| `03-edit-image` | after | 21 | 23.81 | 10 | 31 | 36 | 220 |
| `04-edit-text` | before | 21 | 28.57 | 11 | 31 | 38 | 240 |
| `04-edit-text` | after | 21 | 28.57 | 10 | 31 | 42 | 230 |
| `05-run` | before | 32 | 15.62 | 19 | 31 | 65 | 610 |
| `05-run` | after | 31 | 18.75 | 17 | 31 | 69 | 650 |

Every delta is inside the spread the same side shows cycle to cycle — the two edit states' share of
janky frames ran 14.29–33.33 % across the seven cycles on the first side and 13.64–38.10 % on the
second — and the CPU medians are the same to 10 ms. **The holder does not cost a frame, and it does
not buy one**: an argument list is not where a frame goes, and the pilot is the regression guard the
rule needs rather than a speed-up.

**Why the holder keeps the skipping**, from the Compose compiler's own report — printed by a build
that sets `composeCompiler { reportsDestination = … }` — on the pilot:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.CellHeader(
  stable state: CellHeaderState
  stable onToggleSelected: Function0<Unit>
  …
)
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.CellOutputs(
  stable state: CellOutputsState
  stable onExpand: Function0<Unit>
  stable onAnswerInput: Function1<String, Unit>
)
```

The compiler infers `CellHeaderState` and `CellOutputsState` stable **because they are annotated**
`@Immutable`, not because their fields are: `CellHeaderState` carries a `Cell` and `CellOutputsState`
a `List<CellOutput>`, and the report prints neither as stable. The annotation is therefore a promise
the holder has to keep — it may carry only values the model never mutates in place — and the acts
show as stable because Compose memoizes a lambda where it is passed, which is not true of a lambda
stored into an object the caller builds.

- `app/detekt-baseline-debug.xml` loses two entries, 88 → 86, and nothing is added: both holders sit
  under detekt's constructor threshold at 6 and 5 parameters, and the two composables at 5 and 3
  against a function threshold of 5.
- The rule forbids a holder of acts even where it would shrink the signature further: an inline one
  is a fresh instance at every recomposition, and Compose compares an argument it infers unstable by
  identity, so it never matches and the child recomposes whenever the parent does. A caller that
  wants one argument for the acts must `remember` it where it is built, and that is a second rule
  this one does not need.
- Nothing here exempts a `@Composable` from the parameter rule. `LongMethod` has a composable
  exemption because a composable wires state and children by construction; a parameter list that
  long is a design fact, and an exemption would answer a count with a second count.
- The other 86 entries are drained by applying this rule composable by composable, each batch
  proving the count went down rather than moved: a baseline entry is keyed `Rule:File:text`, so a
  declaration that changes file loses its entry and the entry moves with it.

## What would change it

- A measurement showing an inline `@Immutable` values holder costing frames on a recomposition path.
  The pilot's numbers are the first test of that; a second, on a holder whose parent recomposes per
  keystroke, would be the place to look.
- Kotlin's or Compose's own answer to a long signature arriving (a language feature that makes the
  holder unnecessary). Until then, the two shapes here are the whole set.

## Amendment — 2026-12-13

Amended by [ADR-0240](0240-a-fields-acts-travel-as-one-holder-the-caller-already-owns.md), on one
point: a field's acts may travel as one `@Immutable` holder where the caller builds it out of acts
it already holds, because such a holder compares equal at every recomposition and the child is still
skipped. The refusal of a holder built inline stands, and is what `CellFieldAsksTest` pins.
