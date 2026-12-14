# ADR-0240 — A field's acts travel as one holder when the caller already owns them

Status: accepted
Date: 2026-12-13

## Context

[ADR-0239](0239-a-composables-parameter-holder-holds-values-and-its-acts-stay-parameters.md) set the
shape for a composable over detekt's five-parameter threshold: one `@Immutable` holder of the values
it reads, and its acts as parameters. It refused a holder of acts outright, and gave the reason a
measurement: a lambda built at the call site is a fresh instance at every recomposition, so a holder
carrying it never compares equal, and Compose — which decides to skip a child by comparing its
arguments — reaches the child whenever the parent recomposes.

That refusal leaves the field family unable to meet the rule. `MarkdownCellField` sits at five
parameters with its one act separate, and `RawCellField` sat at nine: four values and **two** acts,
where the two acts alone decide whether it fits. Folding the four values into `CellFieldReading` (the
holder the markdown field already takes) brings it to seven, so the acts have to travel as something
too, or the field cannot leave `app/detekt-baseline-debug.xml` at all.

The reason ADR-0239 refused the holder is not the act, it is **where the lambda comes from**. A cell
field's acts are the cell's, handed down through `EditorCell` and `MarkdownCell`: the composable that
builds the holder already received each act as a parameter, and Compose memoizes a lambda passed to a
composable, so the same instance arrives at every recomposition. Such a holder does compare equal.

## Decision drivers

- The five-parameter rule holds without a suppression, a raised threshold or an `ignoreAnnotated`
  entry, and the field family has one shape rather than two.
- The cost ADR-0239 measured — a field reached on every parent recomposition — must not arrive with
  the holder that removes the count.
- The rule has to be checkable, in a tree that runs its UI tests on a device and its unit tests on a
  JVM.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave `RawCellField` at nine parameters | no churn | the rule stays unmet for the family the baseline is mostly made of |
| Split the field instead of holding its acts | no new type | a field has two acts, not two concerns; the split would move the same two lambdas down a level and make the caller know as much |
| Holder of acts, built inline at the call site | one argument | the case ADR-0239 refused: unequal at every recomposition, so the field recomposes with its parent |
| Holder of acts, built from the acts the caller owns | one argument and still skipped | the caller has to pass its acts through rather than build them — a rule, not a free lunch |

## Decision

A field's acts travel as **`CellFieldAsks`**, an `@Immutable` data class of the two acts, and every
caller builds it out of acts it already holds.

```kotlin
@Immutable
internal data class CellFieldAsks(
  val onSourceEdited: (String) -> Unit,
  val onCaretTaken: () -> Unit = {},
)
```

`RawCellField` and `MarkdownCellField` both take `(state, asks, modifier, input, reading)` — five
parameters, one shape for the family. The caret act defaults to nothing because a markdown field is
never asked for the caret; the default is one value, so a markdown cell compares equal too.

This **narrows** ADR-0239 rather than reversing it. What it refused stands: a holder built inline
around a fresh lambda still costs the skip. What it did not consider is that in this family the acts
are already stable, because they are parameters of the composable that builds the holder.

### What the compiler says

Printed by `:app:compileDebugKotlin` with `composeCompiler { reportsDestination = … }` — the same
route ADR-0239 took, and reverted after the run, since the report is evidence and not a build
setting:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.RawCellField(
  stable state: TextFieldState
  stable asks: CellFieldAsks
  stable modifier: Modifier? = @static <expression>
  input: FocusedCellInput? = @static null
  stable reading: CellFieldReading? = @static <expression>
)
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.MarkdownCellField(
  stable state: TextFieldState
  stable asks: CellFieldAsks
  stable modifier: Modifier? = @static <expression>
  input: FocusedCellInput? = @static null
  stable reading: CellFieldReading? = @static <expression>
)
```

`skippable` is the compiler's own word for "can be skipped when its arguments are unchanged", and
`stable asks` is the holder being admitted to that comparison.

### Why the count is a unit test and not a recomposition counter

The task that produced this asked for "a test that counts whether the field is skipped when its
parent recomposes". That test cannot exist from outside the field, and the reason is not effort:

- Any argument a test supplies that could **count** — a modifier, a state object, a lambda — has to
  differ between the two compositions for the count to be taken, and an argument that differs is
  exactly what makes the field *not* skip. The counter would measure its own change.
- The obvious instrument, `Modifier.composed { runs++ }`, fails both ways. It has no `equals`
  (`androidx.compose.ui.ComposedModifier`, whose only members are its factory and its getter), so a
  fresh instance per test recomposition is unequal and forces the field to recompose; a remembered
  one is equal, so `Layout` is skipped, `materializeModifier` is never called again and the factory
  never runs.
- A counter inside the field's own body would be a test seam in shipped code. This item refuses
  suppressions and shims, and a parameter that exists only for a test is the same trade.

What decides the skip is therefore asserted directly, in `CellFieldAsksTest`, on a JVM:

- `theSameActsTwiceAreOneValue` — the same two act references compare equal, hashCode included;
- `aCaretAskNoCallerGaveIsTheSameValueEveryTime` — the default caret act is one value, which the
  markdown field depends on;
- `anActBuiltAroundItsOwnCaptureIsNotTheSameValue` — the failure mode ADR-0239 predicted, pinned.

Its teeth were shown in the currency this repository uses: with `CellFieldAsks` declared `class`
instead of `data class`, two of the three fail (`expected:<…CellFieldAsks@…> but was:<…>`), and
restoring the `data class` turns them green.

## Consequences

- `app/detekt-baseline-debug.xml` loses **one** `LongParameterList` entry, 77 → 76, and gains none:
  `CellFieldAsks` is a data class, which the rule ignores, and both fields are five parameters
  against a threshold of five. One `OneDotPerExpression` entry is re-keyed, not added, because the
  raw field's modifier chain gained the panel it used to be handed and reads the reading's
  `editing` where it draws.
- The raw field draws its own panel (`modifier.cellEditorBox(reading.editing)`), as the markdown
  field already did, so the reading is honest: every value in it is read by the field that takes it.
- **The rule for a caller**: an act inside `CellFieldAsks` must be one the caller owns. A caller that
  needs to wrap it builds the holder inside `remember`, and there is no caller in `main` that does.
- The family's next member, `CodeCellField`, takes the same two arguments: its values as a reading
  and its nine acts as this holder, which is what makes the acts' cost measurable once rather than
  per composable.

## What would change it

- A measurement showing a `CellFieldAsks` built from stable acts costing frames on a per-keystroke
  path. `scripts/footprint-edits-ab.sh` over the markdown and raw edit states is that measurement,
  and it is the one ADR-0239 left open for a holder whose parent recomposes per keystroke.
- A Compose API that reports a child's compositions from outside it, which would let the test this
  ADR explains away be written as it was first described.

## Amendment — 2026-12-13 (the family's third member, and what the acts cost)

`CodeCellField` takes the same pair now: its twenty values as `CodeFieldReading` - the six settings
scalars inside the `EditorSettings` the caller already holds, and the five code-only readings a
markdown or raw field has no answer for - and its nine acts as `CellFieldAsks`, grown from two to
nine with every new one defaulted to a single no-op value. The field is five parameters,
`(state, asks, modifier, fieldModifier, reading)`, and its two modifiers keep slots of their own
because a `testTag` and a focus observer belong to the field's node rather than to the area it is
framed in.

`app/detekt-baseline-debug.xml` loses its `LongParameterList` entry, 76 → 75, and gains none; no
entry is re-keyed. The compiler prints what the skip rests on:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.CodeCellField(
  stable state: TextFieldState
  stable asks: CellFieldAsks
  stable modifier: Modifier? = @static <expression>
  stable fieldModifier: Modifier? = @static <expression>
  stable reading: CodeFieldReading? = @static <expression>
)
```

**The acts do not cost a frame**, read off `scripts/footprint-edits-ab.sh` on `SM-X216B`: the two
builds installed interleaved cycle by cycle, seven cycles a side, so a battery warming or an `f2fs`
tidying cannot be read as a difference. Medians, and `dumpsys gfxinfo`'s own reading rather than one
computed here - `before` is the field at twenty-nine parameters, `after` this one:

| State | Side | frames | janky % | p50 ms | p90 ms | p99 ms | CPU ms |
|---|---|---|---|---|---|---|---|
| `02-scroll` | before | 431 | 1.86 | 8 | 9 | 19 | 3,200 |
| `02-scroll` | after | 431 | 1.86 | 8 | 9 | 18 | 3,200 |
| `03-edit-image` | before | 21 | 23.81 | 11 | 27 | 36 | 220 |
| `03-edit-image` | after | 21 | 23.81 | 9 | 29 | 38 | 220 |
| `04-edit-text` | before | 22 | 27.27 | 9 | 28 | 40 | 240 |
| `04-edit-text` | after | 22 | 27.27 | 11 | 31 | 40 | 240 |
| `05-run` | before | 31 | 19.35 | 19 | 36 | 65 | 620 |
| `05-run` | after | 33 | 15.62 | 19 | 32 | 61 | 620 |

Every delta is inside the spread the same side shows cycle to cycle: the two edit states' share of
janky frames ran 22.73–28.57 % and 19.05–28.57 % over the seven cycles on the first side, and
19.05–33.33 % on both states on the second. The CPU medians are equal to 10 ms. **Nine acts in one
holder cost nothing measurable on a per-keystroke path** - the one question this ADR left open for a
holder whose parent recomposes per keystroke, answered rather than assumed.

**The caller rule gains its first wrapping callers.** The rule above says a caller that has to build
an act on the spot puts the holder inside `remember`, and records that no caller in `main` did.
`EditorCell` now does: its three language asks are bound to the cell (`completionsAt(cell.id, …)`),
so the holder is remembered against those asks and the cell id. `FileEditorScreen` does too, for its
one layout act. A caller whose acts are its own parameters - the console's prompt, the spaces
dialog's startup script - keeps passing them directly. The rule is therefore not free: a caller that
binds an act pays one `remember`, and the alternative is a field reached on every recomposition of
its caller.

## Amendment — 2026-12-13 (the chrome outside the cell, and a value the menu already had)

The rule is not a field's. The notebook's two chrome composables carried the same shape and take the
same answer:

- **`NotebookBar`** took four acts beside a `NotebookKernelCommands` it already received. The four
  are things the bar asks of a kernel exactly as the menu's rows are, so they joined that value and
  the bar is `(busy, commands, modifier)`. `busy` stays a parameter because it is the one reading
  the bar makes its own decision on - Run All dead and Interrupt live - and folding it in would put
  a value in an object whose fields are otherwise what a *kernel* offers.
- **`NotebookActionsMenu`** took twelve things: four readings and eight acts. They are now one
  `NotebookOverflowCommands` the bar builds from the acts it was handed, which is the rule above
  applied rather than a new one. The bar holds the pickers' outcomes and none of their state, so
  the menu still owns its four `remember`s.

`NotebookBar`'s four are wired by `withBarActs`, a named extension on the value rather than four
more lines in `notebookKernelCommands`: the builder crossed detekt's method length with them, and
the two surfaces are two different things a notebook is asked for. Both holders are `data class`es,
which `LongParameterList` ignores, so the count still moves downward only: 75 → 73, with nothing
added and nothing re-keyed.

**What the skip rests on here is the same equality, pinned the same way.** `NotebookKernelCommandsTest`
and `NotebookOverflowCommandsTest` assert that a value rebuilt from the same act references is one
value, that an unwired one is, and that the failure mode above - an act built on the spot - is not.
Declared `class` instead of `data class`, four of the nine assertions fail and the restore turns
them green. `busy` is not in either value, so the bar is still skipped on a busy change alone.

## Amendment — 2026-12-13 (the document's bar, and an act the screen rebuilds)

The largest parameter list in the package took the same answer, and taught the rule one thing it did
not yet say.

`EditorTopBar` was told twenty-two things: nine readings, twelve acts, and the kernel indicator's
slot. They are now `(reading, acts, kernelIndicator)` — the nine values as `DocumentBarReading`,
which is ADR-0239's shape unchanged, and the twelve acts as `DocumentBarActs`. `DocumentTopBar`, the
private ten-parameter function whose own doc said it existed only to keep the branch above it
readable, is **deleted**: that branch carries what it built, through two private helpers
(`documentBarReading`, `documentBarActs`) in `app/src/main/java/com/jupydroid/app/ui/editor/EditorTopBars.kt`.

`EditorTopBars`, the switcher over the three bars, takes a third holder, `DocumentBarSurroundings`:
the seven things the *screen* supplies that no bar can derive — the outline it lists, the two side
panels its commands activate, the heading jump, the folder browse, and how far the document has been
read. It is not a reading of one bar; it is what the shell offers this document's chrome, and three
values plus four acts as separate parameters is seven against a threshold of five.

### An act the screen rebuilds every recomposition is read, not keyed

`EditorScreen`'s `onHeadingSelected` is `jumpToHeading`, rebuilt at every recomposition because it
closes over the coroutine scope and the `LazyListState` it scrolls — the screen's own comment beside
the outline's `rememberUpdatedState` records it. Keying the twelve-act holder on that act would
rebuild the holder every time the screen recomposes, so the bar would never be skipped: exactly the
failure ADR-0239 refused. The holder is therefore keyed on the `viewModel` that owns eight of the
acts, on the head cell's id the one bound act reads, and on `onShowTableOfContents`, `onShowDebugger`
and `onGoToFolder`, which are the screen's own parameters and arrive stable. The jump is read through
`rememberUpdatedState` instead:

```kotlin
val headingSelected by rememberUpdatedState(surroundings.onHeadingSelected)
return remember(viewModel, head?.id, surroundings.onShowTableOfContents, …) {
  DocumentBarActs(onTableOfContentsHeadingSelected = { headingSelected(it) }, …)
}
```

`DocumentBarSurroundingsTest.aJumpTheScreenRebuildsIsNotTheSameValue` pins the fact that would break
this — two surroundings built around the screen's jump are not one value — so the reason is checkable
rather than a comment.

**And a nullable act's presence is a key.** `DocumentBarActs.onShowTableOfContentsPanel` and
`onShowDebuggerPanel` are null where the shell has no side area, and their presence is what puts the
table of contents button and the debugger's row on screen. A remembered value cannot see a
nullability flip through a `State`, so both are keys; `anOfferedPanelIsAnotherValueThanNone` pins
that the offered panel is not the default.

### What the compiler says

```
restartable skippable scheme("[androidx.compose.ui.UiComposable, [androidx.compose.ui.UiComposable]]") fun com.jupydroid.app.ui.editor.EditorTopBar(
  stable reading: DocumentBarReading
  stable acts: DocumentBarActs
  stable kernelIndicator: Function2<Composer, Int, Unit>? = @static <expression>
)
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.EditorTopBars(
  state: EditorUiState
  viewModel: EditorViewModel
  stable surroundings: DocumentBarSurroundings
)
```

Both bars are still skippable, and all three holders are admitted to that comparison. `state` and
`viewModel` are not marked stable and never were: the switcher is reached whenever the notebook's
state changes, which is what it exists for.

### Consequences

- `app/detekt-baseline-debug.xml` loses **three** `LongParameterList` entries — `EditorTopBar`,
  `EditorTopBars` and the deleted `DocumentTopBar` — 69 → 66, and gains none: the three holders are
  `data class`es, which the rule ignores. No entry is re-keyed: the moved expressions keep their
  exact text in the same files, so the `OneDotPerExpression` entries keyed on them still land.
- Three JVM tests state the contract Compose skips on: `DocumentBarReadingTest` (4),
  `DocumentBarActsTest` (4) and `DocumentBarSurroundingsTest` (4). Declared `class` instead of
  `data class`, **five of the twelve** fail (`expected:<…DocumentBarActs@…> but was:<…>`), and the
  restore turns them green.
- What the rule now says, in one line: an act travels inside a holder when the holder's builder
  already holds it — including one the *screen* rebuilds, which is read through
  `rememberUpdatedState` rather than keyed, and whose nullable presence is a key.

## Amendment — 2026-12-14 (the cell, and a reading whose parent recomposes)

The rule is not a field's and not a bar's either. `EditorCell` took forty-two parameters — twenty-six
values, fifteen acts and its frame's modifier — and takes three: one `EditorCellReading`, one
`EditorCellAsks`, and the modifier. The reading nests `CellHeaderState` and `CellOutputsState` whole,
because those two are what the cell *is*; the seventeen members of its own beside them are what this
cell was told about the document it belongs to.

**The acts take the cell id as an argument**, so one value serves the whole list. Fourteen of the
fifteen are `EditorContent`'s own parameters, which compare by reference, so the value is rebuilt at
every recomposition and still compares equal; the fifteenth is the gutter's long-press, which writes
the list's own `conditionPrompt`, and the list remembers that one rather than building it on the
spot. The cell binds its own id where it already binds its language asks — inside the `remember` it
keeps for `CellFieldAsks` — so no new binding arrives; the ones the list had done move into the
composable that owns the cell.

**The skip is the compiler's**, printed by a build that sets
`composeCompiler { reportsDestination = … }` and reverted after the run:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.EditorCell(
  stable reading: EditorCellReading
  stable asks: EditorCellAsks
  stable modifier: Modifier? = @static <expression>
)
```

Both holders are stable because they are annotated `@Immutable`, not because their fields are: the
reading carries a `Cell`, a `List<CellOutput>` and a `FocusedCellInput`, none of which the compiler
infers stable. The annotation is the promise, and the two JVM tests state the equality it rests on:
`EditorCellReadingTest` (7) and `EditorCellAsksTest` (4). Declared `class` instead of `data class`,
**three of the eleven** fail — `theSameCellTwiceIsOneReading`, `theSameActsTwiceAreOneValue` and
`theFourAsksNoCallerGaveAreTheSameValueEveryTime` — and the restore turns them green.

**The frames**, read off `scripts/footprint-edits-ab.sh` on `SM-X216B`: the two builds installed
interleaved cycle by cycle, seven cycles a side, so a battery warming or an `f2fs` tidying cannot be
read as a difference. Medians, and `dumpsys gfxinfo`'s own reading rather than one computed here —
`before` is the cell at forty-two parameters, `after` this one:

| State | Side | frames | janky % | p50 ms | p90 ms | p99 ms | CPU ms |
|---|---|---|---|---|---|---|---|
| `02-scroll` | before | 435 | 1.87 | 8 | 9 | 20 | 3,220 |
| `02-scroll` | after | 432 | 2.07 | 8 | 9 | 20 | 3,220 |
| `03-edit-image` | before | 21 | 23.81 | 10 | 30 | 38 | 220 |
| `03-edit-image` | after | 22 | 27.27 | 10 | 29 | 40 | 230 |
| `04-edit-text` | before | 22 | 27.27 | 12 | 32 | 40 | 250 |
| `04-edit-text` | after | 22 | 27.27 | 11 | 29 | 40 | 250 |
| `05-run` | before | 34 | 15.62 | 19 | 36 | 57 | 690 |
| `05-run` | after | 33 | 16.13 | 18 | 34 | 57 | 570 |

Every delta is inside the spread the same side shows cycle to cycle: `03-edit-image`'s share of
janky frames ran 21.74–28.57 % over the seven cycles on the first side and 13.04–30.43 % on the
second, and `04-edit-text`'s 13.64–36.36 % against 18.18–31.82 %. The CPU medians are the same to
10 ms on both edit states. **The reading and the asks cost nothing measurable on the state this
change could plausibly move**, which is the case ADR-0239 left open — a holder whose parent
recomposes while the cell is being typed into.

### Consequences

- `app/detekt-baseline-debug.xml` loses `EditorCell`'s `LongParameterList` entry, 65 → 64, and gains
  none: both holders are `data class`es, which the rule ignores. No entry is re-keyed — the cell
  reads the members it chains from into locals named as before, so every expression below keeps its
  exact text and the `OneDotPerExpression` entries keyed on the file are untouched.
- What the rule now says, in one line: an act travels inside a holder whose first argument is the
  subject's id when the caller owns a *list* of subjects, and the composable that owns one keeps the
  `remember` for the single act it has to bind.

## Amendment - 2026-12-14 (the list, and the act the screen cannot wire)

The rule is not a field's, a bar's or a cell's either. `EditorContent` took twenty-six parameters -
seven values, eighteen acts and its frame's modifier - and takes three: one `EditorContentReading`,
one `EditorContentAsks`, and the modifier.

The seven values are ADR-0239's shape unchanged, because they are one reading of one thing - the
document the list windows. Four are values: the state, the outline's headings, the numbering they
carry and the editor settings every cell draws with. The other three are objects the screen owns and
the list aims - the focused cell's `FocusedCellInput`, the `LazyListState` the table of contents and
the keys scroll, and the head cell's `FocusRequester` - carried as the instances the screen holds,
which is the same trade `EditorCellReading.cellInput` makes: the reference is part of the value, and
a fresh one per reading would make every reading unequal.

The acts are one holder because they are one surface's asks: the fourteen on a cell, delivered as
the screen's `EditorCellAsks` so the value the list hands each cell is the one the screen built, and
the four the list answers itself - the frame's focus report, the condition a breakpoint's
long-press asks for, a hardware chord, and an appended cell.

Wiring them is `editorContentAsks(viewModel, onNotebookChord, onAddCell)`, in
`app/src/main/java/com/jupydroid/app/ui/editor/EditorContentAsks.kt`: sixteen of the eighteen are the
view model's own parts, so they are built beside the holder, as `documentBarActs` and `searchAsks`
already are - and the list's own file still imports no view model, so what a composable is handed
stays a value rather than the screen's wiring.

### The one cell act a screen cannot wire

`EditorCellAsks.onGutterLongPress` opens the condition dialog, and that dialog's state is the
list's: a prompt is only ever opened from a composed cell, and a re-read that fails while it is up
must not take the question away with the cells. No screen can answer it, so the field now defaults
to one value and the list replaces it where it composes:

```kotlin
val cells = asks.cells
val cellAsks = remember(cells) { cells.copy(onGutterLongPress = openCondition) }
```

The `remember` is keyed on the value it came from rather than on nothing: a copy rebuilt at every
recomposition would be a new instance per frame, and the cells below it would be reached with it.
`EditorCellAsksTest.theLongPressNoScreenCanWireIsTheSameValueEveryTime` pins the default this rests
on, and `EditorContentAsksTest` builds the screen's holder without it, so the default is the one
path every run exercises.

### What the compiler says

Printed by `:app:compileDebugKotlin` with `composeCompiler { reportsDestination = … }` - the same
route the two amendments above took, and reverted after the run:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.EditorContent(
  stable reading: EditorContentReading
  stable asks: EditorContentAsks
  stable modifier: Modifier? = @static <expression>
)
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.EditorCell(
  stable reading: EditorCellReading
  stable asks: EditorCellAsks
  stable modifier: Modifier? = @static <expression>
)
```

Both holders are `stable` because they are annotated `@Immutable`, not because their fields are: the
reading carries an `EditorUiState`, a `FocusedCellInput`, a `LazyListState` and a `FocusRequester`,
none of which the compiler infers stable. The annotation is the promise, and it is the same promise
`EditorCellReading` already makes. The cell below the list is unchanged by this: it takes the same
two holders it took before, so the skip the last amendment measured is the one that still applies,
and no frame run was repeated for a signature that reaches the same child.

### Consequences

- `app/detekt-baseline-debug.xml` loses `EditorContent`'s `LongParameterList` entry, 64 → 63, and
  gains none: both holders are `data class`es, which the rule ignores. One `OneDotPerExpression`
  entry is deleted with the wiring it named (`EditorScreen.kt`'s `viewModel.kernel.asks`, which is
  now `kernel.asks` inside the builder and therefore one link) and none is added - the reading's
  members are read into locals named as before, so every baselined expression below them keeps its
  exact text.
- The wiring moved into the builder rather than into the screen for a measured reason: `EditorScreen`
  stood at 496 physical lines against the 500-line gate, so a call site carrying both holders inline
  would have pushed it over. It is 483 now, and `EditorContent.kt` went the other way, 459 → 403,
  because twenty-six parameter comments became seven fields and five.
- Three JVM tests state the contract Compose skips on: `EditorContentReadingTest` (7),
  `EditorContentAsksTest` (3) and `EditorCellAsksTest`'s fifth (1). Of those eleven assertions,
  **two fail** with both holders declared `class` instead of `data class` -
  `theSameListTwiceIsOneReading` and `theSameAsksTwiceAreOneValue`, each
  `expected:<…EditorContentReading@…> but was:<…EditorContentReading@…>` - and the restore turns
  them green.
- What the rule now says, in one line: a list takes one reading of its document and one holder of
  its acts, and the act that only it can answer is the one it replaces - inside a `remember` keyed on
  the holder it came from.
