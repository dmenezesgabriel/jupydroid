#!/usr/bin/env python3
"""Reading XML the way a gate needs to: its comments, and nothing else.

**The Android manifest is prose too.** `check_doc_citations.py` scanned `app/src/**/*.kt` and read
no other language under that tree, so four citations of retired plan steps sat in
`app/src/main/AndroidManifest.xml`'s comments - one of them naming an evidence directory - and the
gate reported the tree clean. That is the same defect as reading a shell script with a scanner that
only knows `//`: the gate looked, found nothing it could parse, and called it success.

**An XML comment cannot nest** (`<!--` inside a comment is literal, and `--` is not even legal
there), which is what makes this shorter than `kotlin_source`. **A `CDATA` section is character data
and not a comment either**: `<!--` inside one opens nothing, so a scanner that only looks for the
comment opener reads it as prose - the same defect as a `//` inside a string literal (ADR-0212).
Both openers are therefore found in one walk, and the nearer one wins.

What it does share with `kotlin_source` is the rule that matters: **comments are blanked, not
deleted**, so the result is the same length as the source, character for character, and every line
number a gate reports is the one the file has.

Tests in xml_source_test.py.
"""

from __future__ import annotations

_OPEN, _CLOSE = "<!--", "-->"
_CDATA_OPEN, _CDATA_CLOSE = "<![CDATA[", "]]>"


def xml_comments(source: str) -> str:
    """One XML file's comments, with its markup blanked to spaces.

    ```
    xml_comments('<a/>\\n<!-- why -->\\n')   # '    \\n<!-- why -->\\n'
    ```

    Args:
        source: the contents of one XML file.

    Returns:
        The same text, character for character, with everything outside a comment replaced by a
        space - newlines excepted, so offsets and line numbers survive.
    """
    kept: list[str] = []
    at = 0
    while at < len(source):
        region = _next_region(source, at)
        if region is None:
            kept.append(_blanked(source[at:]))
            break
        start, stop, comment = region
        kept.append(_blanked(source[at:start]))
        kept.append(source[start:stop] if comment else _blanked(source[start:stop]))
        at = stop
    return "".join(kept)


def _next_region(source: str, at: int) -> tuple[int, int, bool] | None:
    """The next comment or `CDATA` section at or after [at], as `(start, stop, is_comment)`."""
    comment = source.find(_OPEN, at)
    cdata = source.find(_CDATA_OPEN, at)
    if cdata >= 0 and (comment < 0 or cdata < comment):
        return cdata, _past(source, cdata, _CDATA_OPEN, _CDATA_CLOSE), False
    if comment < 0:
        return None
    return comment, _past(source, comment, _OPEN, _CLOSE), True


def _past(source: str, start: int, opener: str, closer: str) -> int:
    """The index just past the [closer] ending the region opened at [start], or the end of the file."""
    end = source.find(closer, start + len(opener))
    return len(source) if end < 0 else end + len(closer)


def _blanked(markup: str) -> str:
    """The same span with every character but a newline replaced by a space."""
    return "".join("\n" if char == "\n" else " " for char in markup)
