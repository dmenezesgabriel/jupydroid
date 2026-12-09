#!/usr/bin/env python3
"""Reading Kotlin source the way a gate needs to: without its prose.

**A comment is not a point of use, and two gates in this repository have now learned that the hard
way.** `check_palette_consumers.py` reported a palette field as *read* because a KDoc in
`terminal/TerminalPalette.kt` named it (fixed there). `check_ui_dimensions.py` then refused
`theme/CornerRadius.kt` over the sentence *"`TOGGLE_CORNER = 8.dp`, a number chosen against
nothing"* - prose whose whole job is to explain the rule the gate enforces. Same defect,
two gates, so the scanner has one home rather than a copy each.

**A scanner rather than a regex**, for the reason `resolve_vscode_theme.strip_jsonc` is one: a
regex that treats `//` as a comment anywhere eats the second half of `"https://x/y"`, and whatever
is named after that on the same line disappears with it. Block comments **nest**, which Kotlin
allows and JSON does not, so the closer is counted rather than searched for.

**Comments are blanked, not deleted**, which is what lets a gate keep reporting line numbers:
`check_ui_dimensions.py` names a line and reads the line *above* a declaration to find its KDoc, and
a scanner that swallowed a block comment's newlines would renumber the rest of the file. The result
is the same length as the source, character for character.

**One walk, stepped by token**, and the two renderers are its two halves. They carried a copy of the
walk each until one megabyte of Kotlin cost 12.7 s of CPU: both copied the rest of the file at every
character and emitted a character at a time. [_spans] finds the next opener with the regex engine's
own search, so a run of code is one match and one slice, and the pair cannot disagree about where a
comment starts because there is one answer.

Tests in kotlin_source_test.py.
"""

from __future__ import annotations

import re
from collections.abc import Iterator

#: Everything in a Kotlin file that opens prose or a literal. `\"\"\"` precedes `\"` so a raw string
#: opens as one token, and the search carries a position so it never copies the rest of the file.
_TOKEN = re.compile(r'"""|"|\'|//|/\*')

#: The two openers that begin a comment rather than a string or character literal.
_COMMENT_OPENERS = ("//", "/*")


def without_comments(source: str) -> str:
    """Kotlin source with its comments blanked to spaces and its string literals left alone.

    Newlines survive inside a blanked comment, so every offset and every line number in the result
    is the one it had in [source].

    ```
    without_comments('// why\\nval c = palette.cell')   # '      \\nval c = palette.cell'
    ```

    Args:
        source: the contents of one `.kt` file.

    Returns:
        The same text with every comment replaced by spaces, the same length as what went in.
    """
    return _rendered(source, keep_comments=False)


def comments_only(source: str) -> str:
    """Kotlin source with its *code* blanked to spaces and only its comments left.

    The complement of [without_comments], rendering the same [_spans] walk's other half. Offsets and
    line numbers are the ones [source] had, which is what lets a gate report a line.

    ```
    comments_only('// why\\nval c = palette.cell')   # '// why\\n                   '
    ```

    Args:
        source: the contents of one `.kt` file.

    Returns:
        The same text with every non-comment character replaced by a space, the same length as what
        went in.
    """
    return _rendered(source, keep_comments=True)


def _rendered(source: str, keep_comments: bool) -> str:
    """[source] with one half blanked to spaces and the other left as it was, newlines kept.

    Args:
        source: the contents of one `.kt` file.
        keep_comments: True keeps the comments, False keeps the code and the literals.

    Returns:
        The same text, character for character, as long as what went in.
    """
    out: list[str] = []
    cursor = 0
    # The gaps between spans are code, so a gap is blanked exactly when the comments are kept.
    for start, stop, is_literal in _spans(source):
        out.append(_blanked(source[cursor:start]) if keep_comments else source[cursor:start])
        out.append(source[start:stop] if keep_comments != is_literal else _blanked(source[start:stop]))
        cursor = stop
    out.append(_blanked(source[cursor:]) if keep_comments else source[cursor:])
    return "".join(out)


def _spans(source: str) -> Iterator[tuple[int, int, bool]]:
    """Each comment and each string literal of [source], in file order.

    Yields:
        `(start, stop, is_literal)`, where `stop` is exclusive and `is_literal` tells a string or
        character literal from a comment. A `//` comment stops at its newline, which the next span
        never covers, so both renderers keep it.
    """
    at, end = 0, len(source)
    while (token := _TOKEN.search(source, at)) is not None:
        opener, start = token.group(0), token.start()
        if opener == "//":
            newline = source.find("\n", start)
            stop = end if newline < 0 else newline
        elif opener == "/*":
            stop = _past_block_comment(source, start)
        else:
            stop = _past_literal(source, start)
        yield start, stop, opener not in _COMMENT_OPENERS
        at = stop


def _blanked(comment: str) -> str:
    """One comment as the whitespace that stands in for it, its own newlines kept."""
    return "".join("\n" if char == "\n" else " " for char in comment)


def _past_block_comment(source: str, at: int) -> int:
    """The index just past the `/*` opening at `at`, counting nested openers as Kotlin does."""
    depth, end = 0, len(source)
    while at < end:
        opener, closer = source.find("/*", at), source.find("*/", at)
        if closer < 0:
            return end
        if 0 <= opener < closer:
            depth, at = depth + 1, opener + 2
        else:
            depth, at = depth - 1, closer + 2
            if depth == 0:
                return at
    return end


def _past_literal(source: str, at: int) -> int:
    """The index just past the string or character literal starting at `at`."""
    quote = '"""' if source.startswith('"""', at) else source[at]
    at, end = at + len(quote), len(source)
    while at < end:
        if quote != '"""' and source[at] == "\\":
            at += 2
        elif source.startswith(quote, at):
            return _past_quote_run(source, at) if len(quote) == 3 else at + len(quote)
        else:
            at += 1
    return end


def _past_quote_run(source: str, at: int) -> int:
    """The index just past the run of quotes that closes a raw string.

    Kotlin closes one at the **last** triple of the run - its grammar spells the closer
    `'"'* '\\"\\"\\"'` - so a literal written with four quotes each side holds one quote of content.
    Stopping at the first triple left a quote over to open a fresh literal, and every comment for
    the rest of the file was read as string content: `DiskWorkspaceSearcherTest` carried a citation
    of a deleted document past `check_doc_citations.py` that way, and four other test files hid 86
    comment lines between them.
    """
    while at < len(source) and source[at] == '"':
        at += 1
    return at
