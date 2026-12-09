#!/usr/bin/env python3
"""Reading shell and Python source the way a gate needs to: its prose, and nothing else.

The counterpart of `kotlin_source.comments_only`, and it exists because that scanner was being run
over `.sh`, `.py` and `.c` files by `check_doc_citations.py`. A Kotlin scanner finds no `//` in a
shell script, so every one of those files came back with no prose at all and was reported clean
while carrying citations - 16 of them in `tools/rootfs/`.

**Shell is a line scanner, and a `#` there is not always a comment**: `echo "# not a comment"` has
one in a string, `${#list[@]}` is a length, and `$#` is the argument count. Quote state is tracked
per line, which is where shell strings end for this purpose - a gate reads prose, and prose does not
span a heredoc.

**Python is read by Python's own tokenizer** (ADR-0212). The rule a gate needs is "a comment, or a
triple-quoted string that opens a statement", and a delimiter search cannot tell that from a triple
quote *inside* a one-line string: `s = 'he wrote \"\"\"x\"\"\"'` was read as a docstring, so code
became prose. `tokenize` is the platform's own answer to which spans are which, it reports columns in
characters, and it streams, so the walk holds no copy of the file.

**Comments are kept and code is blanked, not deleted**, so every line number in the result is the one
it had in the source and a gate can name the line it found.

Tests in script_source_test.py.
"""

from __future__ import annotations

import io
import tokenize

_QUOTES = ("'", '"')
#: The two triple-quote openers Python has; a STRING token beginning with one is a docstring candidate.
_TRIPLES = ('"""', "'''")

#: What may precede a triple-quoted string that starts a statement: nothing, or the line before. A
#: bracket cannot be open there - Python has no statement inside one - so an operand is excluded by
#: this set alone, and a depth counter would be a rule the tokenizer already guarantees.
_STATEMENT_START: frozenset[int | None] = frozenset({None, tokenize.NEWLINE, tokenize.INDENT, tokenize.DEDENT})


def hash_comments(source: str) -> str:
    """The `#` comments of one shell or Python file, with its code blanked to spaces.

    ```
    hash_comments('OUT=dest  # why\\n')   # '          # why\\n'
    ```

    Args:
        source: the contents of one `.sh`, `.py` or other `#`-commented file.

    Returns:
        The same text, character for character, with everything outside a comment replaced by
        spaces.
    """
    return "".join(_comment_of(line) for line in source.splitlines(keepends=True))


def python_prose(source: str) -> str:
    """One Python file's prose: its `#` comments and its docstrings, with its code blanked.

    ```
    python_prose('x = 1  # why\\n')   # '       # why\\n'
    ```

    Args:
        source: the contents of one `.py` file.

    Returns:
        The same text, character for character, with everything that is neither a comment nor a
        triple-quoted string opening a statement replaced by spaces.
    """
    return _prose_rendered(source, _prose_spans(source))


def _comment_of(line: str) -> str:
    """One line's comment, blanked up to where it starts."""
    start = _comment_start(line)
    if start is None:
        return _blanked(line)
    return _blanked(line[:start]) + line[start:]


def _comment_start(line: str) -> int | None:
    """The index of the `#` that opens this line's comment, or None when there is none."""
    quote: str | None = None
    index = 0
    while index < len(line):
        char = line[index]
        if char == "\\":
            index += 2
            continue
        if quote:
            quote = None if char == quote else quote
        elif char in _QUOTES:
            quote = char
        elif char == "#" and not _is_expansion(line, index):
            return index
        index += 1
    return None


def _is_expansion(line: str, index: int) -> bool:
    """Whether the `#` at [index] belongs to `${#name}` or `$#` rather than opening a comment."""
    return line[max(0, index - 2) : index] == "${" or line[max(0, index - 1) : index] == "$"


def _prose_spans(source: str) -> list[tuple[int, int]]:
    """Each comment and each statement-opening triple-quoted string of [source], as absolute offsets.

    A file the tokenizer cannot finish - an unterminated string, a bad indent - keeps the spans read
    before the error, so a gate reads the prose of a file that is mid-edit rather than none of it.
    """
    starts = _line_starts(source)
    spans: list[tuple[int, int]] = []
    previous: int | None = None
    try:
        for token in tokenize.generate_tokens(io.StringIO(source).readline):
            if token.type == tokenize.COMMENT:
                spans.append((_absolute(token.start, starts), _absolute(token.end, starts)))
            elif token.type == tokenize.STRING and _opens_a_statement(token, previous):
                spans.append((_absolute(token.start, starts), _absolute(token.end, starts)))
            if token.type not in (tokenize.NL, tokenize.COMMENT):
                previous = token.type
    except tokenize.TokenError, IndentationError:
        return spans
    return spans


def _opens_a_statement(token: tokenize.TokenInfo, previous: int | None) -> bool:
    """Whether [token] is a triple-quoted string that starts a statement - what a docstring is.

    An argument of a call follows `(`, `,` or an operator, so it is an operand and not prose: the
    previous significant token is what tells a statement's first token from one inside it.
    """
    return token.string.startswith(_TRIPLES) and previous in _STATEMENT_START


def _line_starts(source: str) -> list[int]:
    """The absolute offset each line of [source] starts at, indexed by the tokenizer's 1-based row."""
    starts = [0]
    for line in source.splitlines(keepends=True):
        starts.append(starts[-1] + len(line))
    return starts


def _absolute(position: tuple[int, int], starts: list[int]) -> int:
    """The absolute offset of a tokenizer `(row, column)`; the column counts characters on that row."""
    row, column = position
    return starts[row - 1] + column


def _prose_rendered(source: str, spans: list[tuple[int, int]]) -> str:
    """[source] with every character outside [spans] replaced by a space, its newlines kept."""
    kept: list[str] = []
    cursor = 0
    for start, stop in sorted(spans):
        kept.append(_blanked(source[cursor:start]))
        kept.append(source[start:stop])
        cursor = stop
    kept.append(_blanked(source[cursor:]))
    return "".join(kept)


def _blanked(text: str) -> str:
    """[text] as the whitespace that stands in for it, its own newlines kept."""
    return "".join("\n" if character == "\n" else " " for character in text)
