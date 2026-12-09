# ADR-0212 — Python's prose is what its own tokenizer names, not what a delimiter search guesses

Status: accepted
Date: 2026-12-08

## Context

`check_doc_citations.py` reads the prose of every tracked source file, because a citation of a deleted
document lives in a comment. For Python it called `script_source.python_prose`, which found a `"""` or
`'''` with `str.find` and treated everything from the opener to the next one as a docstring.

That is a guess about Python's string grammar, and the grammar disagrees. A triple quote **inside a
one-line string** is three characters of that string, not a delimiter:

```
python_prose("s = 'he wrote \"\"\"x\"\"\"'")
# '          """x"""     '   <- code, read as prose
```

The same guess made every triple-quoted *constant* prose. `DATA = """..."""` is an expression operand,
not a docstring, and this tree holds 88 such tokens in `scripts/`, `tools/` and `app/src/` - every one
of them a test fixture (a logcat capture, an XML dump, a shell script). A path in one of those read as
a citation is a commit blocked on a finding nobody wrote. `xml_source.xml_comments` had the same defect
in its own syntax: a `<!--` inside a `CDATA` section is character data, and the scanner read it as a
comment.

This is the class `kotlin_source` already answers: **a comment marker inside a literal is not prose**,
which is why that scanner steps over strings and character literals instead of searching for `//`
(ADR-0210). The Python reader was the one member of the family that searched.

## Decision drivers

- A gate that reads code as prose reports a citation nobody wrote, and the commit it blocks cannot
  satisfy it. False positives are the expensive direction for this gate, because the message looks
  like a real finding.
- Python's string grammar is Python's: prefixes (`r`, `b`, `f`, `rb`), escaped quotes, line
  continuations, and a triple quote that only delimits at a statement's start. A second lexer for it
  would be a rule fixed in one place and not the other - ADR-0210's failure mode.
- Offsets and line numbers are the output's contract: the result is the same length as the source and
  every newline survives, so a gate can name the line it found.
- The gate runs on every commit over the whole tree, so the walk streams and its cost is part of the
  commit's.

## Options considered

| Option | Pro | Con |
|---|---|---|
| Keep the delimiter search | Nothing to change, 0.24 s of CPU per 1 MiB | Reads a triple quote inside a string as prose, and every triple-quoted constant with it |
| A hand-written Python string-state scanner | No dependency, linear | A second lexer for a language we run, with prefixes, escapes and continuations to get wrong |
| The stdlib `tokenize` | The platform's own reading: COMMENT and STRING spans exactly, columns in characters, streams | Pure-Python tokenizer: 0.32 s of CPU per 1 MiB against 0.24 s |
| `ast.parse` and `ast.get_docstring` | Docstrings by node, exactly | A 1 MiB file's AST is far past the 16 MB peak that `script_source_test.py` bounds, and its columns are UTF-8 byte offsets |

## Decision

`script_source.python_prose` walks `tokenize.generate_tokens`: a `COMMENT` token is prose, a `STRING`
token that starts with a triple quote and **opens a statement** is prose, and every other character is
blanked to a space with its newlines kept. "Opens a statement" is the previous significant token being
`NEWLINE`, `INDENT`, `DEDENT` or the start of the file; an operand follows `(`, `,` or an operator, so
`dedent(` on one line and a triple quote on the next is code. No bracket counter is needed: Python has
no statement inside a bracket, so that token can never precede one. Offsets come from the tokenizer's
`(row, column)` through a line-start table. A file it cannot finish keeps the spans read before the
error, so a tree mid-edit is read for what it has.

`xml_source.xml_comments` finds `<!--` and `<![CDATA[` in one walk and lets the nearer one win: a
`CDATA` section is blanked like markup, because a comment opener inside it opens nothing.

## Consequences

- A megabyte of Python costs 0.32 s of CPU and 4.7 MB at peak, against 0.24 s and 4.7 MB for the
  delimiter search; the 16 MB bound in `script_source_test.py` still holds, and the gate's own output
  on this tree is unchanged (0 findings before and after).
- The 88 triple-quoted tokens that were read as prose are now code. None of them was a citation, and
  reading them as prose was the false-positive surface this closes.
- A triple-quoted string that is a bare statement inside an `if` or `for` suite is still prose: it opens
  a statement, and it is text a person wrote in the file. A docstring is the common case, not the test.
- What a future reader will be tempted to "fix": the 30% cost, by going back to searching for the
  opener. The search is what was wrong; the cost buys the platform's own grammar, and the property
  that would fail is `script_source_property_test.py`'s `test_it_keeps_every_docstring_and_comment_and_no_code`.
- ADR-0210's "the same shape for Python" is superseded for `python_prose` only: the shape is still one
  walk and one renderer, but the spans come from the tokenizer rather than from an opener search.
