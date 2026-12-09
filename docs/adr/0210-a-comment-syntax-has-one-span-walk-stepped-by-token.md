# ADR-0210 — A comment syntax has one span walk, stepped by token, and both readers render it

Status: accepted
Date: 2026-12-07

## Context

The commit gate reads prose out of source, and it needs two halves of the same answer: the code without
its comments (`without_comments`) and the comments without the code (`comments_only`). Their docstrings
have promised since they were written that the two "share its scanner so the two cannot disagree about
where a comment starts". They did not: each carried its own copy of the lexing rules — line comments,
**nested** block comments, raw strings that close at the last triple of a run of quotes, escapes — and each
walked its input a character at a time by **copying the rest of the file** (`rest = source[at:]`) to ask
what came next, then emitting one character per iteration.

The cost was the gate's: `check_doc_citations.py` runs on every commit, and it ran the scanner **twice per
file** — once per search — so a Kotlin file's prose was walked twice at a quadratic price. One megabyte of
Kotlin cost 12.7 s of CPU per call; the 1772 `.kt` files in this tree cost 5.9 s per pass.

Duplication here had already cost two defects that the shared docstring was supposed to prevent: a KDoc
naming a palette field was read as a use of it, and a `//` inside `"https://…"` ate the rest of a line.
Both were found in one reader and fixed there, and the other reader was not.

## Decision drivers

- One home for the lexing rules, because a rule fixed in one reader and not the other is a gate that
  reports less while passing — ADR-0016's failure mode in a different module.
- The two halves are complements: a test pins that no character survives both renderers. A pair that
  walks its own copy cannot keep that promise except by luck.
- Linear cost, since the gate runs on every commit and on every file.
- Offsets and line numbers are the output's contract: a gate names a line, so a blanked comment keeps its
  newlines and the result is the same length as the source.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Two copies, each left as it was | No change to review | The rules can drift again; both are quadratic; 5.9 s a pass |
| One shared walk, still stepping by character | One home for the rules; linear if the suffix copy goes | A Python iteration per byte: seconds over an 8.5 MB tree |
| One shared walk, stepping by token with a searched regex | One home; a run of code is one match and one slice | Needs care that the alternation order matches the old precedence (`\"\"\"` before `\"`) |
| Delete comments instead of blanking them | Simplest writer | Loses the offsets the gates report lines from |
| A parser (tree-sitter, a Kotlin grammar) | Correct by construction | A new dependency and a grammar for a gate that needs two answers, not a syntax tree |

## Decision

`kotlin_source._spans` is the one walk: it yields `(start, stop, is_literal)` for every comment and every
string or character literal, finding the next opener with a regex searched from a position, so a run of
code costs one match and one slice. Block comments keep their nesting by counting openers and closers
found with `str.find`; literals keep their escape loop. `without_comments` and `comments_only` are three-line
renderers over it, and the pair that cannot disagree is a test.

`script_source.python_prose` takes the same shape for Python: docstring spans as sorted ranges instead of a
set of every character index inside one — 1 MiB held 657k indices, 70.5 MB at peak, against 6.1 MB for
ranges — joined in one walk with the `#` comments.

The gate that calls them scans once and hands the prose to both searches (`problems_in`), because the scan
is the caller's and there is exactly one of it per file.

## Consequences

- `comments_only` over the tree falls from 5.89 s to 0.54 s of CPU and `without_comments` from 5.42 s to
  0.56 s, with byte-identical output on all 1772 tracked `.kt` files; the citation gate falls from 18.8 s
  to 9.1 s of wall time.
- A megabyte of Kotlin is scanned within 2 s of CPU in `kotlin_source_test.py`; a clock would have measured
  the host's neighbours (AGENTS.md), and the bound is process CPU for that reason.
- Adding a comment syntax is one alternation in `_TOKEN` and one closer rule, not a second reader.
- The Python span reader is bounded by `tracemalloc`'s peak rather than a clock, because its CPU gap
  measured 3× where its byte gap is 11×.
