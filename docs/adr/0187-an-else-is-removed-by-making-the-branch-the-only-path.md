# ADR-0187 — An `else` is removed by making the branch the only path, never by renaming the keyword

Status: accepted
Date: 2026-12-01

## Context

`AGENTS.md` (code style) states the rule twice — "early returns over nested ifs" and "Max 2 levels of
indentation" — and `NoElse` (`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoElse.kt`) counts
one finding per `else` keyword and per `when` entry's `else ->`. The rule's predicate is pinned in
`detekt-rules/src/test/resources/cases/ElseBranches.kt`: an `if` without `else` and an exhaustive
`when` report nothing.

The tree has 822 leaves. Roughly 460 `if` `else`s sit in expression position (Kotlin's ternary),
roughly 169 in statement position, 16 `else ->` arms sit on enum or sealed subjects, and 162 sit on
open subjects or subject-less `when`. Each class has an obvious wrong repair: an expression `else`
"removed" by an `if` statement that assigns twice, a subject-less `when`'s `else ->` "removed" by an
`else if`, or a sealed `when`'s `else -> error(…)` "removed" by keeping the error under a different
name. Each of those moves the finding or hides the variant, and none makes the code flatter.

The repair runs for months across every module, so the shapes have to be decided once rather than
re-argued at each of 822 sites.

## Decision drivers

- The reader reaches the point of a function from the left margin, without holding earlier conditions.
- A new variant of a sealed type or enum fails compilation until it is handled, rather than falling
  into a catch-all arm.
- A conversion preserves evaluation order and side effects; the existing tests are the oracle.
- The repair must be reviewable in small units, so the shapes have to be mechanical enough to apply
  one area at a time.

## Options considered

| Option | Pro | Con |
|---|---|---|
| `when` on the predicates instead of `if/else` | One construct for many conditions | A subject-less `when` still needs `else ->`; the finding moves, not disappears |
| Invert every condition and keep two branches | Small diff | Swaps which path is indented; the happy path still sits under a condition |
| Restructure per class (guard clause, exhaustive arm list, `?:`/`takeIf`, per-arm return) | Deletes the second path instead of relabelling it | More thought per site; some sites need a helper to stay flat |
| Exempt expression-position `else` | Kotlin's ternary is idiomatic | Leaves half the leaves in the tree and the rule unenforced at its stated scope |

## Decision

**A branch is removed by making it the only path to its result; a keyword is never swapped for
another keyword.** Per class:

- **`when` over a sealed type or enum** — list every variant explicitly. An `else -> error(…)`
  arm becomes the variant list it was guarding, so the compiler proves the new shape exhaustive and
  fails on the next variant (`principle-open-closed`).
- **`else` in statement position** — a guard clause: `if (condition) { …; return/continue/throw }`,
  then the rest of the function unindented. An `else if` chain becomes one guard per condition and a
  final unwrapped result.
- **`else` in expression position** — `a.takeIf { condition } ?: b` when the receivers are side-effect
  free and evaluation order is unchanged; otherwise a block-bodied helper that returns per arm and
  ends with the unconditional result.
- **`when` over an open subject or without a subject** — restructure until the subject is exhaustive
  (a sealed type or enum computed once) or the construct returns per arm from a block body. Never
  `else ->` → `else if`: that relabels the finding.

## Consequences

Easy: a new enum or sealed variant becomes a compile error at every `when` that handles it, and a
function's main path reads from the left margin. Reviewers can name the shape a diff should have
taken, and the census is a command rather than a judgment call.

Hard: some sites genuinely need the second path for a value that is not a sealed type — a `String`
parse or an `Int` range — and those gain a small helper or an explicit enum, which is more code than
the `else` was. That extra code buys the exhaustiveness the rule exists for.

A future reader will be tempted to restore `else ->` on a sealed `when` "to be safe" or to keep
`else -> error(…)` as an assertion. Both hide the next variant from the compiler; the exhaustive
variant list is the assertion. Expression `if/else` sites will also look shorter than their
`takeIf`/`?:` replacement; keep the replacement when a test covers the site, because the rule counts
the keyword, not the diff size.

The rule keeps its baselines as a ratchet until the last area lands; a commit removes only its own
files' ids. When no `NoElse:` id remains, the rule fails on the first new `else` in any compilation
the gate runs.
