# ADR-0238 — The file-length rule measures physical lines

Status: accepted
Date: 2026-12-13

## Context

The working agreement says no Kotlin file may exceed 500 lines, and the commit hook that enforced
it counted **non-blank** lines: `awk 'NF'` over the staged files. Two numbers answered to one word,
and the gap was up to 48 lines per file. Measured on this tree before its largest files were split:

| File | Physical lines (`wc -l`) | Non-blank lines (`awk 'NF'`) | Passed the gate |
|---|---|---|---|
| `app/src/main/java/com/jupydroid/app/data/space/StdioLanguageServer.kt` | 529 | 477 | yes |
| `app/src/main/java/com/jupydroid/app/WorkspaceDestinations.kt` | 513 | 496 | yes |
| `app/src/main/java/com/jupydroid/app/ui/editor/FindTopBar.kt` | 512 | 476 | yes |
| `app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerScreen.kt` | 511 | 488 | yes |
| `app/src/main/java/com/jupydroid/app/ui/editor/EditorScreen.kt` | 503 | 500 | yes |
| `app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt` | 502 | 483 | yes |

It was also the only gate under `scripts/` with no `_test.py`. Every other one carries a fixture
that fails it, run by the `maestro-gate-tests` hook; a shell loop written before that convention
could not demonstrate it failed at all. A gate whose red has never been seen is a claim, not a
check, and this one had been passing files a reader counting with `wc -l` would refuse.

## Decision drivers

- The number a reader can check is the number the gate must enforce. A comment may state a fact;
  it may not state one the mechanism contradicts.
- A gate earns its place by failing: the fixture that proves it is a test, not a memory of one run.
- Kotlin is the only tree the rule has ever been applied to here, and nothing in this decision
  widens it.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep counting non-blank lines | comments and spacing do not count toward what a reader scrolls | the enforced number is not the stated one; a 501-line file passed at 480 |
| Physical lines, still a shell loop | no second interpreter | nothing can test it but shell, when the convention's tests are Python |
| Physical lines, a Python gate with a test | the rule's number, decided in one place, a red fixture kept | a new file where a shell loop was enough |

## Decision

A line is a physical line, blank or not. `scripts/check_file_line_length.py` counts newlines plus a
final unterminated line — which is exactly `wc -l` for every file this tree can hold, since
`.editorconfig` sets `insert_final_newline = true` — and names the file, its count and the limit.
`check_file_line_length_test.py` pins the fixture that passed before: 501 physical lines of which
480 are non-blank.

The hook still sees only the staged `.kt` files, and that is deliberate. A file arrives at 501
lines by being staged, so the commit that creates it is the commit that refuses it; a whole-tree
arm would check the same tree a second time and explain a second number. The whole-tree proof is
the same number asked of a shell, over every file rather than the staged ones:

```sh
find app/src -name '*.kt' -exec wc -l {} + | awk '$1>500 && $2!="total"'
```

## Consequences

- A comment-heavy file counts its blanks and comments against the ceiling. The six files above were
  split by responsibility rather than reworded to fit, and a file that reads 500 by eye and 501 by
  `wc` is refused — which is the rule.
- The ceiling has not moved, and it is not lowered to keep the tree green: lowering it, or exempting
  a file kind, answers one measurement with a second number, which is the defect this replaces.
- An unreadable staged file raises rather than passing quietly; the hook fails either way.
- `.kts`, the shell and the Python under `scripts/` still have no arm, so the rule's prose is wider
  than this gate. Widening it is a decision with its own cost — those trees are as long as the
  app's — and it is not made here.
- detekt's `LargeClass` is not the whole-tree arm for this: it counts the lines inside one class,
  and a 501-line file of small declarations passes it, which is why the file rule needs its own
  measure.
