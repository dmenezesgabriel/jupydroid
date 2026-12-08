"""Properties over check_evidence_citations.py: which run directory a text names, for every text.

The tree is local and gitignored, so a path into it resolves only on the disk that ran the flow, and
the gate's job is to find one named run in prose a person reads (ADR-0132). That is a shape, not a
list: the name may be a word, an identifier, a date or a decimal, and it may be backticked, linked,
parenthesised or assigned. The example-level tests beside this file pin one of each; what they cannot
say is that the found name is the *whole* name, is found wherever it sits, and that the policy and a
placeholder - which name the tree itself - are not one (ADR-0211).

The generator writes the name and its surroundings, so the oracle is what was drawn.
"""

from __future__ import annotations

import unittest

from check_evidence_citations import cites_evidence_dir
from hypothesis import strategies as st
from property_runs import runs

#: The tree's name and the slash that opens a directory inside it.
TREE = "evidence/"

#: What a directory's name may hold: anything but whitespace, a closing backtick or parenthesis, or
#: a slash, which ends it.
NAME_ALPHABET = "abcXYZ019._-:,~+"

#: What may stand before the tree's name without becoming part of the same word.
BEFORE = ("", "(", "`", "[", " ", "// ", "E=", "> ", "../", "/", '"')

#: What may follow a named directory and end it. A closing bracket does not: the gate's name holds
#: everything but whitespace, a backtick, a closing parenthesis and a slash, so `]` is part of it.
AFTER = ("", "`", ")", " ", "\n", "\t", "/notes.md")

#: What glues the tree's name to a longer word, which is then a different word and no directory.
JOINING = "abcXYZ019_-."

#: What follows the slash when the text names the tree itself: a placeholder, a glob, or nothing.
PLACEHOLDERS = ("", " ", "<step>/", "<a>/b", "*", "**/*logcat*.txt", "…", "./")


def _name() -> st.SearchStrategy[str]:
    """A directory's name: a name character, then anything a name may hold."""
    first = st.text(alphabet="abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789", min_size=1, max_size=1)
    return st.tuples(first, st.text(alphabet=NAME_ALPHABET, max_size=5)).map("".join)


def _named() -> st.SearchStrategy[tuple[str, str]]:
    """A text that names one run directory, and the directory the gate must report."""
    return st.builds(
        lambda before, name, after: (before + TREE + name + after, TREE + name),
        st.sampled_from(BEFORE),
        _name(),
        st.sampled_from(AFTER),
    )


class NamedDirectoryTest(unittest.TestCase):
    """A run named anywhere in the text, reported whole and only as far as the name reaches."""

    @runs(st.lists(_named(), min_size=1, max_size=3))
    def test_a_named_run_directory_is_found_whole_wherever_it_appears(self, named: list[tuple[str, str]]) -> None:
        text = " ".join(spelled for spelled, _ in named)
        expected = [cited for _, cited in named]

        self.assertEqual(expected, cites_evidence_dir(text), f"citations in {text!r}")

    @runs(st.lists(st.sampled_from(PLACEHOLDERS), min_size=1, max_size=3))
    def test_a_placeholder_a_glob_or_the_bare_tree_names_no_directory(self, tails: list[str]) -> None:
        """The policy names the tree itself, and a placeholder or a glob stands for a run that is not one."""
        text = " ".join(TREE + tail for tail in tails)

        self.assertEqual([], cites_evidence_dir(text), f"citations in {text!r}")

    @runs(st.text(alphabet=JOINING, min_size=1, max_size=4), _name())
    def test_a_word_that_only_ends_in_the_tree_name_is_not_a_citation(self, glue: str, name: str) -> None:
        """`myevidence/a` is one word, and the gate read the tree's name inside it.

        A false positive is the expensive direction for a gate whose message looks like a finding
        (ADR-0212), so the name is only a citation when nothing word-like joins it on the left.
        """
        text = glue + TREE + name

        self.assertEqual([], cites_evidence_dir(text), f"citations in {text!r}")


if __name__ == "__main__":
    unittest.main()
