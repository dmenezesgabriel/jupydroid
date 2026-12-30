# ADR-0241 — A screen's dependency set travels as one value its destination builds

Status: accepted
Date: 2026-12-14

## Context

[ADR-0245](0245-a-composables-parameter-holder-holds-values-and-its-acts-stay-parameters.md) set the
rule for a composable over detekt's five-parameter threshold: one `@Immutable` holder of the values it
reads, its acts as parameters, and a split where the parameters are several unrelated concerns rather
than one reading. [ADR-0246](0246-a-fields-acts-travel-as-one-holder-the-caller-already-owns.md)
narrowed it four times for a field, a bar, a cell and a list.

`EditorScreen` — the composable a notebook's `NavEntry` draws — took **thirty-eight** parameters and
sat in `app/detekt-baseline-debug.xml`:

| Class | Count | What they are |
|---|---|---|
| values | 27 | the notebook (`notebookId`, `opening`), **21 that are exactly `EditorViewModel`'s constructor** (six ports, the application scope, the run counter, the three registries, the Space, the kernelspec catalogue, the wheel index, four fakes), and six the screen draws or publishes with (`workspaceRepository`, `documentSharer`, the three shell holders, `twoPane`, `reveal`) |
| acts | 9 | the two panel activations, the folder browse, the document open, the way out, the console, the shell's save-as, the moved path, the reveal's acknowledgement |
| the rest | 2 | the frame's `modifier` and the `viewModel` the default builds |

The case does not fit ADR-0245's two answers. It is not *a reading of one subject* — nothing is being
read; it is the set of collaborators the screen and its view model are **built from**. And it is not
"several unrelated concerns that happened to land in one function", so a split would move twenty-one
constructor arguments one composable further down rather than remove them.

## Decision drivers

- The working agreement's five-parameter rule holds without a suppression, a raised threshold or an
  `ignoreAnnotated` entry, and `app/detekt-baseline-debug.xml` drains rather than re-keys.
- The dependency set is already one thing at the one place that has it: `WorkspaceDestinations`'s
  `EditorDestination` holds the ports, the container, the handles, the strip and the chrome, and
  enumerated all twenty-seven in an argument list that had to stay in step with the screen's.
- A screen is not on a per-keystroke path, and no frame budget may be spent buying the count: the
  holders have to be values Compose can admit to a skip where a caller can give them.
- The shape must carry to the other screen roots this work touches — `FileEditorScreen` today, the
  panels and the non-composable constructors after it — so that one rule answers each of them.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Leave the entry in the baseline | no churn | the rule stays unmet for the largest signature in the app |
| One holder of the values *and* the acts | one argument; the literal reading of "one setup value" | `EditorDestination` binds five of the nine acts on the spot (`backStack.remove(editor)`, the console's session, `saveTabAs`, the moved path, the two `choose` lambdas), so the combined value compares unequal at every recomposition of the strip **and** makes the twenty-seven equal values unequal with it |
| Split the screen into a wrapper and a body | no new type | the wrapper would forward the same twenty-seven arguments; ADR-0245's shallow-wrapper refusal |
| A values holder **plus** an asks holder, the same pair every other surface already takes | the rule's own shape; each holder can still compare equal on its own | four parameters instead of one, and the destination still names every field once |

## Decision

`EditorScreen` takes `(setup, asks, modifier, viewModel)`.

- **`EditorScreenSetup`** is the 27 values, an `@Immutable data class`, and it carries one method:
  `editorViewModel()`, which builds `EditorViewModel` from the twenty-one members that *are* its
  constructor. That mapping is the depth in this holder — the call site no longer names a port twice,
  once for the screen and once for the view model, and a port the screen gains is added in one file.
- **`EditorScreenAsks`** is the nine acts, the same shape `CellFieldAsks`, `EditorCellAsks` and
  `DocumentBarActs` already take. The five a caller may leave unwired default to one no-op value.
- `viewModel` stays a parameter, defaulted to `viewModel { setup.editorViewModel() }`, because five
  instrumented tests drive a view model they built themselves.

It is not one holder because ADR-0246's allowance has a precondition this call site does not meet:
an act travels inside a holder when the *builder already holds it*. `EditorDestination` builds five
of the nine, and the one it builds around `saveTabAs` cannot even be remembered — the strip hands
`TabbedDocumentPane`'s content a fresh `saveTabAs` lambda at every recomposition, so a `remember`
keyed on it would rebuild every time. Two holders keep what can compare equal apart from what cannot
yet.

### What the compiler says

Printed by `:app:compileDebugKotlin` with `composeCompiler { reportsDestination = … }` — the same
route ADR-0245 and ADR-0246 took, and reverted after the run, since the report is evidence and not a
build setting:

```
restartable skippable scheme("[androidx.compose.ui.UiComposable]") fun com.jupydroid.app.ui.editor.EditorScreen(
  stable setup: EditorScreenSetup
  stable asks: EditorScreenAsks
  stable modifier: Modifier? = @static <expression>
  viewModel: EditorViewModel? = @dynamic <expression>
)
```

Both holders are `stable` because they are annotated `@Immutable`, not because their fields are: the
setup carries ports and three registries the compiler infers no stability for. `viewModel` is
`@dynamic` — a `ViewModel` is not a value — which the compiler admits to the comparison by instance
under strong skipping, and that instance is the one `viewModel { }` remembers.

**The screen is admitted to the skip; it does not take it on the strip's account, and this ADR does
not claim it does.** A skippable composable is skipped when its arguments compare equal, and
`EditorScreenAsks` is rebuilt at every recomposition of `EditorDestination` from five lambdas bound
there — `saveTabAs`'s newest instance among them. So the screen is reached whenever the strip above it
is, exactly as it was at thirty-eight parameters: nothing here spends a frame and nothing buys one.
The equality the two holders state is what a caller that owns every act would need to take the skip,
and it is pinned by tests rather than assumed.

## Consequences

- `app/detekt-baseline-debug.xml` loses `EditorScreen`'s `LongParameterList` entry, 63 → 62, and gains
  none: both holders are `data class`es. No `OneDotPerExpression` entry is re-keyed or added — the
  screen reads its members into locals named exactly as the parameters were, so every baselined
  expression below keeps its text.
- Two JVM tests state the equality contract: `EditorScreenSetupTest` (5) and `EditorScreenAsksTest`
  (4). Declared `class` instead of `data class`, **three of the nine** fail
  (`theSameDependenciesTwiceAreOneValue`, `theSameActsTwiceAreOneValue` and
  `theActsNoCallerGaveAreTheSameValueEveryTime`) and the restore turns them green.
- **The rule for a caller**: a field left at its default is a fresh instance at each construction, so
  a caller that needs the setup to compare equal passes every one. `EditorDestination` does.
- The screen's file is 483 → 326 physical lines and the destination's 430 → 427, because twenty-four
  parameter comments became twenty-seven field comments in a file of their own.
- What the rule now says, in one line: **a screen root's parameters are the set it is built from,
  which travels as one value the destination that owns those collaborators builds, with the acts
  beside it in a second holder** — and only a caller that owns every act can make the pair compare
  equal.

## What would change it

- A measurement showing the destination's two holders handed down to a screen that *is* skippable
  costing frames. The answer is already known and would be one `remember` in the destination, keyed
  on the acts it binds — which `saveTabAs`'s fresh lambda currently makes worthless.
- A `viewModel` composition local or a screen root that no longer takes its view model as a parameter,
  which would let the screen be skippable and make the holders' equality load-bearing rather than
  stated.

## Amendment — 2026-12-14 (the plain-file screen, and where one holder is right)

`FileEditorScreen` — the composable a plain file's `NavEntry` draws — took the same answer the
notebook's did. It was told fifteen parameters and now takes `(setup, asks, modifier, viewModel)`:

- **`FileEditorScreenSetup`** is the nine values: the file it opens, the eight that are exactly
  `FileEditorViewModel`'s constructor, and the search result it was opened to land on. Its
  `fileEditorViewModel()` is the depth, in the same place `EditorScreenSetup.editorViewModel()` is.
- **`FileEditorScreenAsks`** is the four acts, `onBack` the only one every caller wires.

`app/detekt-baseline-debug.xml` loses its entry, 62 → 60, and gains none; no `OneDotPerExpression` or
`IgnoredReturnValue` entry is re-keyed, because the screen reads its members into locals named exactly
as the parameters were. The file is 382 → 329 physical lines. The compiler prints the screen
`restartable skippable` with `stable setup` and `stable asks`; as with the notebook screen it is not
skipped on the strip's account, because `FileEditorDestination` builds the asks on the spot.

**And a case the rule had not met: an effect that emits nothing.** `ImportedNotebookEffect` — the
VIEW intent — was told six things and now takes one: `NotebookLanding`, a holder of the request, the
container, the stack, the two acts that finish it and the snackbar a refusal is reported through,
whose `land(reportScope)` hides the import and the scope a snackbar is shown on. It is **one** holder
where the two screens take a setup and an asks pair, and ADR-0246's allowance is why: the builder,
`MainNavigation`, already holds every act. The screens split because a screen is compared for a skip
and an act rebuilt on the spot would deny it; an effect has no skip to lose — it emits nothing, and
its one observable is the key of its `LaunchedEffect`, which is the shared notebook. A value rebuilt
at each recomposition therefore costs nothing and buys no claim, and `NotebookLanding` carries no
`@Immutable` for the same reason.

**Teeth and coverage.** Three JVM test files pin the value contract: `FileEditorScreenSetupTest` (4),
`FileEditorScreenAsksTest` (4) and `NotebookLandingTest` (4), each comparing holders built from one
set of references and each differing when one reference differs. `NotebookLandingTest` also lands a
shared notebook through `land` and lands a refused one, asserting what the effect relies on: the
request is consumed either way, and only a landed one is opened.
