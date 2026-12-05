# ADR-0188 — A function past two levels hands its inner block to a named unit

Status: accepted
Date: 2026-12-03

## Context

`AGENTS.md` (code style) states "Max 2 levels of indentation", and `NestedControlFlowDepth`
(`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NestedControlFlowDepth.kt`) counts it: every
`if`, `when`, `for`, `while`, `do..while` and `try` adds a level, every lambda adds a level, and a
nested named `fun` or `class` starts a fresh count. The predicate is pinned in
`detekt-rules/src/test/resources/cases/NestedControlFlow.kt`, and
`NestedControlFlowDepthTest.theAllowedDepthIsConfigurable` pins that the threshold is the config's.

The rule is active in `config/detekt/detekt.yml` at `allowedDepth: 2`, and eleven
`detekt-baseline-<compilation>.xml` files hold 644 `NestedControlFlowDepth:` ids: 238 in `:app`'s main
sources, 104 in its unit tests, 241 in its instrumented tests, and 61 across `:extension-api`,
`:extensions:git` and `:extensions:ai` (`:detekt-rules` holds none). Thirty-three of those ids name a
function that no longer nests that deep, so the reports behind them count 611 findings. A green
detekt run therefore says nothing about whether a function is flat.

The debt is not one shape. Some sites are `if` nesting whose inner branch exits; some are a loop or
a `when` arm holding a block; many are lambda-driven — a Compose content block inside another
content block, a `forEach { if (…) … }` inside a `buildJsonObject`, a `runTest { withContext { … } }`
in a test. Each class has an obvious wrong repair: inverting a condition only moves which path is
indented, swapping `if` for `when` keeps the nesting, wrapping the block in `run { }` or `let { }`
*adds* a level because a lambda is a level, and an extracted pass-through wrapper satisfies the
counter without making the code easier to read.

The repair runs across 648 sites and every module, so the shapes have to be decided once rather
than re-argued at each site.

## Decision drivers

- A reader reaches the point of a function from the left margin, holding one condition at a time.
- A named unit must earn its name: it is the behaviour the block performs, not a wrapper added to
  reset a counter.
- A conversion preserves evaluation order and side effects; the existing tests are the oracle.
- The work must be reviewable in small units, so the shapes are mechanical enough to apply one area
  at a time and the ratchet tightens with each commit.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Invert the condition and keep both branches | Smallest diff | Swaps which path is indented; the happy path still sits under a condition |
| Swap `if` for `when` | One construct for several conditions | The construct still nests; the finding moves, not disappears |
| Wrap the block in `run { }`/`let { }` | Keeps the diff local | A lambda is a level in the predicate, so the depth grows |
| Extract the inner block into a named function or composable | Deletes the nesting and names the behaviour | More thought per site; some sites need parameters hoisted |
| Suppress or raise `allowedDepth` | Nothing to repair | Leaves the debt and makes the stated rule unenforced |

## Decision

**Past two levels, the inner block becomes its own named unit; a construct is never traded for
another that still nests.** Per class:

- **A branch that exits** — a guard clause at the top of the body: `if (condition) return/continue/
  throw`, then the rest of the function unindented. This is the first repair to try.
- **A branch that does not exit** — extract the inner block into a private function whose name
  states what it does, or invert and guard where that reads as the same rule.
- **A `when` arm or a loop body past the limit** — its own named function, taking the arm's or the
  loop's bindings as parameters.
- **A collection lambda containing a decision** — `filter`/`mapNotNull`/`takeIf` before the terminal
  operation when evaluation order and side effects are unchanged; otherwise a named helper.
- **A Compose content block past the limit** — a named private `@Composable` for the block, with the
  state and callbacks it needs as parameters. Extracting a composable is the unit Compose already
  asks for; it is not a wrapper.
- **A `buildJsonObject` tree past the limit** — a named sub-builder returning `JsonObject`, or a
  filter chain where the `if` only decides whether to `put`.
- **A test body past the limit** — the same shapes; extract an arrange/act helper only when its
  name adds meaning, and never change what the test asserts. A site with no coverage gets a
  characterization test before it is touched.

The extracted unit is a real unit: if the block cannot be named for what it does, the function is
telling you the data shape is wrong and the repair belongs at the caller.

## Consequences

Easy: a function's main path reads from the left margin, and the extracted name becomes the place a
future reader looks for that behaviour. Reviewers can name the shape a diff should have taken, and
the census is a command rather than a judgment call.

Hard: some sites genuinely need a helper that is smaller than the code it replaces, and a Compose
extraction can force parameters that were previously closed over. That extra parameter is the
dependency the block always had; the extraction makes it visible. A future reader will be tempted
to "simplify" a helper back into its caller, or to add `run { }` to keep a diff small — both
restore the nesting the rule exists to remove, and the census will fail on the first one.

The rule keeps its baselines as a ratchet until the last area lands; a commit removes only its own
files' ids. When no `NestedControlFlowDepth:` id remains, the rule fails on the first depth-3
function in any compilation the gate runs.
