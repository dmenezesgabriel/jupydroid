"""Properties over xml_source.py: which regions a gate reads as a comment, over every arrangement.

The example tests beside this file pin a comment spanning lines, an unterminated one, and the fact
that XML comments do not nest. What they cannot say is that every region which is *not* a comment is
blanked wherever it sits - and the syntax has one such region that carries a comment opener inside
it: a `CDATA` section is character data, so `<!--` inside one opens nothing (ADR-0212).
"""

from __future__ import annotations

import unittest
from dataclasses import dataclass

from hypothesis import strategies as st
from property_runs import runs
from xml_source import xml_comments


@dataclass(frozen=True)
class _Fragment:
    """One region of an XML document, and whether the gate reads it as a comment."""

    text: str
    comment: bool


#: The token boundary between two regions: XML text, and no prefix of it can join a neighbour into a tag.
_SEPARATOR = "\n"


def _fragment() -> st.SearchStrategy[_Fragment]:
    return st.one_of(_markup(), _text(), _comment(), _cdata())


def _markup() -> st.SearchStrategy[_Fragment]:
    return st.sampled_from(["<manifest>", "</manifest>", '<a attr="1"/>', '<?xml version="1.0"?>', "<a><b/></a>"]).map(
        lambda text: _Fragment(text, comment=False)
    )


def _text() -> st.SearchStrategy[_Fragment]:
    return st.text(alphabet="abc XYZ019.,:;'\"", max_size=6).map(lambda text: _Fragment(text, comment=False))


def _comment() -> st.SearchStrategy[_Fragment]:
    """A comment's body never holds `--`, which XML forbids and which would close it early."""
    body = st.text(alphabet="abc XYZ019.,:;'\"#*!<>", max_size=8)
    return body.map(lambda text: _Fragment(f"<!-- {text} -->", comment=True))


def _cdata() -> st.SearchStrategy[_Fragment]:
    """A CDATA section carrying a comment opener, which is text there and not a comment."""
    parts = st.lists(st.sampled_from(["a", " ", "<!--", "-->", "<![", "'", '"', "#"]), max_size=4)
    return parts.map(lambda pieces: _Fragment("<![CDATA[" + "".join(pieces) + "]]>", comment=False))


def _document(fragments: list[_Fragment]) -> tuple[str, list[tuple[int, int, bool]]]:
    """The document the fragments spell, and each fragment's `(start, stop, comment)` in it."""
    spans, at = [], 0
    for index, fragment in enumerate(fragments):
        if index:
            at += len(_SEPARATOR)
        spans.append((at, at + len(fragment.text), fragment.comment))
        at += len(fragment.text)
    return _SEPARATOR.join(fragment.text for fragment in fragments), spans


def _blanked(text: str) -> str:
    """[text] as the whitespace that stands in for it, its own newlines kept - the documented contract."""
    return "".join("\n" if character == "\n" else " " for character in text)


class XmlCommentsPropertyTest(unittest.TestCase):
    """A comment is kept verbatim; markup, text and CDATA are blanked, at the offsets they had."""

    @runs(st.lists(_fragment(), min_size=1, max_size=6))
    def test_only_a_comment_survives_and_every_other_region_is_blanked(self, fragments: list[_Fragment]) -> None:
        source, spans = _document(fragments)
        result = xml_comments(source)

        self.assertEqual(len(source), len(result), f"length changed for {source!r}")
        self.assertEqual(source.count("\n"), result.count("\n"), f"a newline moved in {source!r}")
        for start, stop, comment in spans:
            expected = source[start:stop] if comment else _blanked(source[start:stop])
            self.assertEqual(expected, result[start:stop], f"region {source[start:stop]!r} of {source!r}")


if __name__ == "__main__":
    unittest.main()
