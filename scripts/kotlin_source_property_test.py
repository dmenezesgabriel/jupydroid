"""Properties over kotlin_source.py: what a Kotlin file's comments and literals are, for every one.

The example-level tests beside this file pin the shapes a bug report carried - a raw string that
closes at the last triple of a run of quotes, an `https://` inside a literal. What they cannot say is
that the rule holds for *every* arrangement of those shapes, and that is what a gate which reads
thousands of files needs (ADR-0211). The generator emits token-complete fragments and the property
asserts at each fragment's own offset, so nothing here restates the scanner's private walk: only what
the two public functions promise - the same length, the same newlines, every comment blank and every
literal kept.
"""

from __future__ import annotations

import unittest
from dataclasses import dataclass

from hypothesis import strategies as st
from kotlin_source import comments_only, without_comments
from property_runs import runs


@dataclass(frozen=True)
class _Fragment:
    """One token-complete piece of a Kotlin file, and whether Kotlin reads it as prose."""

    text: str
    prose: bool


#: Everything Kotlin reads as code: no quote, backslash, slash or `#`, so a fragment never opens a token.
_CODE_ALPHABET = "abcXYZ019 _=().,+*;:[]{}<>!?&|%^~-"

#: What may sit inside a line comment - every opener among it, so the scanner has to keep the first.
_PROSE_ALPHABET = "abc XYZ019._-ü#:*/'\"()"

#: The token boundary between two fragments: a newline cannot merge a neighbour into a longer token.
_SEPARATOR = "\n"


def _fragments() -> st.SearchStrategy[list[_Fragment]]:
    """A file as an arbitrary sequence of code, comments and literals, in any order."""
    return st.lists(_fragment(), min_size=1, max_size=8)


def _fragment() -> st.SearchStrategy[_Fragment]:
    return st.one_of(_code(), _line_comment(), _block_comment(), _string(), _raw_string(), _character())


def _code() -> st.SearchStrategy[_Fragment]:
    return st.text(alphabet=_CODE_ALPHABET, max_size=8).map(lambda text: _Fragment(text, prose=False))


def _line_comment() -> st.SearchStrategy[_Fragment]:
    return st.text(alphabet=_PROSE_ALPHABET, max_size=8).map(lambda body: _Fragment(f"// {body}\n", prose=True))


def _block_comment() -> st.SearchStrategy[_Fragment]:
    """A comment nested [depth] deep, because Kotlin's block comments nest and the closer is counted."""
    body = st.text(alphabet="abc XYZ019.,;:'\"#\n", max_size=6)
    return st.builds(
        lambda depth, text: _Fragment("/* " * depth + text + " */" * depth, prose=True),
        st.integers(min_value=1, max_value=3),
        body,
    )


def _string() -> st.SearchStrategy[_Fragment]:
    """A quoted string carrying every comment opener, escapes included, and never a bare newline."""
    parts = st.lists(st.sampled_from(["a", " ", "//", "/*", "#", '\\"', "\\\\", "ü"]), max_size=6)
    return parts.map(lambda pieces: _Fragment('"' + "".join(pieces) + '"', prose=False))


def _raw_string() -> st.SearchStrategy[_Fragment]:
    """A raw string, which Kotlin closes at the last triple of a run: three to five quotes end it.

    Its body may hold a quote but never three in a row: a run of three closes the literal, so the
    fragment would end early and the fragment after it - a comment included - would be read as its
    content. A body opening with three quotes does exactly that (the empty literal closes, and a
    name plus three more opens a second one), and the filter is what keeps the promise above that
    every fragment is token-complete.
    """
    parts = st.lists(st.sampled_from(["a", " ", "//", "/*", "#", "'", '"', "ü", "\n"]), max_size=6)
    return st.builds(
        lambda pieces, quotes: _Fragment('"""' + "".join(pieces) + '"' * quotes, prose=False),
        parts.filter(_holds_no_triple_quote),
        st.integers(min_value=3, max_value=5),
    )


def _holds_no_triple_quote(pieces: list[str]) -> bool:
    """True when no run of three quotes sits in a raw string's body, where Kotlin would close it."""
    return '"""' not in "".join(pieces)


def _character() -> st.SearchStrategy[_Fragment]:
    """A character literal, escapes included: `'\\n'` and `'\\''` are single characters."""
    return st.sampled_from(["a", " ", "ü", "\\'", "\\\\", "\\n"]).map(
        lambda body: _Fragment("'" + body + "'", prose=False)
    )


def _literal_with_a_marker() -> st.SearchStrategy[_Fragment]:
    """A string whose body carries both comment openers, so prose read there is a comment that is not."""
    return st.builds(
        lambda marker: _Fragment(f'"// /* {marker} */ //"', prose=False),
        st.text(alphabet="ab 09", max_size=4),
    )


def _document(fragments: list[_Fragment]) -> tuple[str, list[tuple[int, int, bool]]]:
    """The file the fragments spell, and each fragment's `(start, stop, prose)` in it.

    A newline separates two fragments, because a fragment is token-complete only at a boundary no
    neighbour can merge into: two empty strings side by side spell four quotes in a row, which Kotlin
    reads as a raw string's opener, and the fragment after it would no longer start where this test
    says it does.
    """
    spans, at = [], 0
    for index, fragment in enumerate(fragments):
        if index:
            at += len(_SEPARATOR)
        spans.append((at, at + len(fragment.text), fragment.prose))
        at += len(fragment.text)
    return _SEPARATOR.join(fragment.text for fragment in fragments), spans


def _blanked(text: str) -> str:
    """[text] as the whitespace that stands in for it, its own newlines kept - the documented contract."""
    return "".join("\n" if character == "\n" else " " for character in text)


def _newlines(text: str) -> list[int]:
    """Where every newline in [text] sits, which is what keeps a gate's line numbers true."""
    return [index for index, character in enumerate(text) if character == "\n"]


class ProseAndCodeAreComplementaryTest(unittest.TestCase):
    """The two readers answer one question, and each fragment lands on exactly one side of it."""

    @runs(_fragments())
    def test_without_comments_keeps_the_length_the_newlines_and_every_literal(self, fragments: list[_Fragment]) -> None:
        source, spans = _document(fragments)
        result = without_comments(source)

        self.assertEqual(len(source), len(result), f"length changed for {source!r}")
        self.assertEqual(_newlines(source), _newlines(result), f"a newline moved in {source!r}")
        for start, stop, prose in spans:
            expected = _blanked(source[start:stop]) if prose else source[start:stop]
            self.assertEqual(expected, result[start:stop], f"fragment {source[start:stop]!r} of {source!r}")

    @runs(_fragments())
    def test_comments_only_keeps_the_length_the_newlines_and_blanks_every_literal(
        self, fragments: list[_Fragment]
    ) -> None:
        source, spans = _document(fragments)
        result = comments_only(source)

        self.assertEqual(len(source), len(result), f"length changed for {source!r}")
        self.assertEqual(_newlines(source), _newlines(result), f"a newline moved in {source!r}")
        for start, stop, prose in spans:
            expected = source[start:stop] if prose else _blanked(source[start:stop])
            self.assertEqual(expected, result[start:stop], f"fragment {source[start:stop]!r} of {source!r}")


class LiteralMarkerPropertyTest(unittest.TestCase):
    """A `//` inside a literal is never prose - the defect `"https://x/y"` caused in two gates."""

    @runs(st.lists(_literal_with_a_marker(), min_size=1, max_size=4))
    def test_a_comment_marker_inside_a_literal_is_never_prose(self, fragments: list[_Fragment]) -> None:
        source, spans = _document(fragments)
        result = comments_only(source)

        self.assertNotIn("//", result, f"a literal's marker was read as a comment in {source!r}")
        for start, stop, _ in spans:
            self.assertEqual(_blanked(source[start:stop]), result[start:stop], f"literal {source[start:stop]!r}")
        self.assertIn("//", without_comments(source), f"a literal's own text was blanked in {source!r}")


if __name__ == "__main__":
    unittest.main()
