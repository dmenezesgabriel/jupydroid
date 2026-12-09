"""Properties over check_doc_citations.py: every citation in a comment, for every prose arrangement.

The example-level tests beside this file pin one shape each - a possessive plan code, a spec URL that
carries the word `reference`. What they cannot say is that the rule holds at every offset of every
line, and a gate that reads thousands of files needs that: a rule that misses a prefix, or reports a
line one above the one it found, blocks a commit on a message that names the wrong place (ADR-0211).

The generator writes lines of filler with a citation dropped at an arbitrary place, so nothing here
restates a pattern: only what the reader promises - every occurrence is reported, once, at the line it
sits on, and a run of characters inside a longer word is not one.
"""

from __future__ import annotations

import unittest
from dataclasses import dataclass

from check_doc_citations import citations_in
from hypothesis import strategies as st
from property_runs import runs


@dataclass(frozen=True)
class _Citation:
    """A span a comment writes, what the gate reports for it, and what ends it when it follows.

    `reported` is the gate's own vocabulary rather than the span: a run directory is reported as the
    tree's name and a gitignored checkout by the checkout directory's name alone, because the message
    a commit is blocked on names the directory that resolves to nothing.

    `cut_by` is the alphabet that ends the shape when appended to it, and empty where nothing does:
    a digit continues a code's number and a letter its optional suffix, so a code ending in a number
    takes neither and stays a code with anything glued after it. Where a letter merely extends a
    match (a deleted document's name followed by another extension letter) the table says so rather
    than the property pretending otherwise.
    """

    text: str
    reported: str
    cut_by: str = ""


#: What may follow a code and end it: a letter, which no number continues, or `_`.
LETTERS = "abcXYZ_"

#: Every character that may join a word: the letters above and the digits a number continues.
WORD_ALPHABET = LETTERS + "019"

#: One of each shape the gate bans, in the spelling the fixes in this family answered. `reported` is
#: what `citations_in` prints, which is the whole span for everything but the two directories.
CITATIONS: tuple[_Citation, ...] = (
    _Citation("P6d", "P6d", cut_by=WORD_ALPHABET),
    _Citation("P6b-0", "P6b-0"),
    _Citation("Step 8", "Step 8"),
    _Citation("step 8.7", "step 8.7"),
    _Citation("sub-step 2", "sub-step 2"),
    _Citation("X2h", "X2h", cut_by=WORD_ALPHABET),
    _Citation("U5c", "U5c", cut_by=WORD_ALPHABET),
    _Citation("audit-a1", "audit-a1"),
    _Citation("docs/PLAN.md", "docs/PLAN.md"),
    _Citation("docs/environment-fidelity.md", "docs/environment-fidelity.md"),
    _Citation("docs/backlog.md", "docs/backlog.md"),
    _Citation("JD-041", "JD-041", cut_by=LETTERS),
    _Citation("OPS-006", "OPS-006", cut_by=LETTERS),
    _Citation("AUD-012", "AUD-012", cut_by=LETTERS),
    _Citation("evidence/p1g-x", "evidence/"),
    _Citation("reference/research_repos/x.ts", "reference/"),
)

#: Words that are prose a comment is free to write, so the filler around a citation never carries one.
FILLER = (
    "the",
    "launcher",
    "reads",
    "config",
    "HTTP1",
    "CP437",
    "ipykernel",
    "value",
    "moved",
    "one",
    "at",
    "a",
)


@dataclass(frozen=True)
class _Line:
    """One line of a comment, and the citations the gate must name on it."""

    text: str
    hits: list[str]


def _line() -> st.SearchStrategy[_Line]:
    """A comment line: filler words and citations, in any order."""
    return st.lists(st.one_of(st.sampled_from(FILLER), st.sampled_from(CITATIONS)), min_size=1, max_size=4).map(_spell)


def _spell(pieces: list[str | _Citation]) -> _Line:
    """The line those pieces spell, and the citations the gate must report on it."""
    words = [piece.text if isinstance(piece, _Citation) else piece for piece in pieces]
    hits = [piece.reported for piece in pieces if isinstance(piece, _Citation)]
    return _Line("// " + " ".join(words), hits)


def _documents() -> st.SearchStrategy[tuple[str, list[tuple[int, str]]]]:
    """A comment of several lines, and every `(line, citation)` it has, in the order the gate prints."""
    return st.lists(_line(), min_size=1, max_size=5).map(_document)


def _document(lines: list[_Line]) -> tuple[str, list[tuple[int, str]]]:
    """The text those lines spell, and its citations numbered by the line each sits on."""
    expected = [(number, hit) for number, line in enumerate(lines, start=1) for hit in line.hits]
    return "\n".join(line.text for line in lines) + "\n", sorted(expected)


def _word(alphabet: str = WORD_ALPHABET) -> st.SearchStrategy[str]:
    """One or more characters that make a neighbour part of the same word."""
    return st.text(alphabet=alphabet, min_size=1, max_size=3)


def _cut_with_tail() -> st.SearchStrategy[tuple[_Citation, str]]:
    """A citation and a tail drawn from the alphabet that ends it, as the two together."""
    return st.one_of(
        [
            st.builds(lambda tail, citation=citation: (citation, tail), _word(citation.cut_by))
            for citation in CITATIONS
            if citation.cut_by
        ]
    )


def _merged_words() -> st.SearchStrategy[str]:
    """A citation fused into a longer word, on either side or on both where that ends it being one.

    The sides are drawn apart on purpose: fusing both at once leaves the leading boundary as the
    reason nothing matches, so a shape that lost its trailing one would still look clean.
    """
    both = st.builds(lambda pair, before: before + pair[0].text + pair[1], _cut_with_tail(), _word())
    before_only = st.builds(lambda citation, before: before + citation.text, st.sampled_from(CITATIONS), _word())
    after_only = st.builds(lambda pair: pair[0].text + pair[1], _cut_with_tail())
    return st.one_of(both, before_only, after_only)


class BannedCitationTest(unittest.TestCase):
    """What the reader promises a gate that has to print the line it found the citation on."""

    @runs(_documents())
    def test_every_citation_is_reported_once_at_its_own_line(self, document: tuple[str, list[tuple[int, str]]]) -> None:
        text, expected = document
        found = [(line, cited) for line, cited, _ in citations_in(text)]

        self.assertEqual(expected, found, f"citations in {text!r}")

    @runs(st.lists(_merged_words(), min_size=1, max_size=3))
    def test_a_citation_fused_into_a_longer_word_is_not_one(self, words: list[str]) -> None:
        """`HTTP1` and `CP437` are prose, and so is a plan code a letter or digit has swallowed."""
        text = "// " + " ".join(words) + "\n"

        self.assertEqual([], citations_in(text), f"citations in {text!r}")


if __name__ == "__main__":
    unittest.main()
