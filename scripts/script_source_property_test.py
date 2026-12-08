"""Properties over script_source.py: which `#` is a comment, and which triple quote is a docstring.

The example tests beside this file pin the shell shapes a defect carried - `echo "# not a comment"`,
`${#list[@]}`, an escaped quote. The property asserts the same rules over every arrangement of them,
and over the Python half it asserts the one thing the docstring rule needs: a triple quote that sits
*inside* a literal is not prose (ADR-0211). The generated documents are built here, so their spellings
and marker offsets are known facts rather than a second implementation of the scanner.
"""

from __future__ import annotations

import unittest
from dataclasses import dataclass

from hypothesis import strategies as st
from property_runs import runs
from script_source import hash_comments, python_prose


@dataclass(frozen=True)
class _Line:
    """One line of a shell file, and where in it a comment opens - None when nothing there is prose."""

    text: str
    comment_at: int | None


#: Shell code for a generated line: no `#`, quote, backslash or `$`, so nothing here starts a token.
_SHELL_CODE = "abcXYZ019 _=./:+-"

#: What may sit inside a `#` comment, quotes and openers included, so the first `#` is the only one.
_HASH_PROSE = "abc XYZ019._-ü#*/'\"()"


def _shell_code_line() -> st.SearchStrategy[_Line]:
    return st.text(alphabet=_SHELL_CODE, max_size=8).map(lambda body: _Line(f"{body}\n", None))


def _shell_commented_line() -> st.SearchStrategy[_Line]:
    prefix = st.text(alphabet=_SHELL_CODE, max_size=8)
    prose = st.text(alphabet=_HASH_PROSE, max_size=8)
    return st.builds(lambda code, body: _Line(f"{code} #{body}\n", len(code)), prefix, prose)


def _shell_quoted_hash_line() -> st.SearchStrategy[_Line]:
    """A `#` inside a quoted string, which is a character the command keeps, not a comment."""
    body = st.text(alphabet="abcXYZ019 #", max_size=6)
    return st.builds(
        lambda quote, text: _Line(f"echo {quote}{text}{quote}\n", None),
        st.sampled_from(["'", '"']),
        body,
    )


def _shell_expansion_line() -> st.SearchStrategy[_Line]:
    """`${#name}` is a length and `$#` is the argument count, so neither opens a comment."""
    return st.sampled_from(["n=${#list[@]}\n", "echo $#\n", "echo ${#value}\n"]).map(lambda text: _Line(text, None))


def _shell_escaped_quote_line() -> st.SearchStrategy[_Line]:
    """An escaped quote is not a string opener, so the `#` after it is still prose."""
    body = st.text(alphabet=_SHELL_CODE, max_size=6)
    return st.builds(lambda text: _Line(f'echo \\" {text}# real\n', len(text) + len('echo \\" ')), body)


def _shell_shebang_line() -> st.SearchStrategy[_Line]:
    return st.just(_Line("#!/bin/sh\n", 0))


def _shell_lines() -> st.SearchStrategy[list[_Line]]:
    one_line = st.one_of(
        _shell_code_line(),
        _shell_commented_line(),
        _shell_quoted_hash_line(),
        _shell_expansion_line(),
        _shell_escaped_quote_line(),
        _shell_shebang_line(),
    )
    return st.lists(one_line, min_size=1, max_size=6)


def _expected_hash_comments(lines: list[_Line]) -> str:
    """Each line of [lines] as the `#` comments this test knows it placed, code blanked to spaces."""
    expected = []
    for line in lines:
        without_newline = line.text[:-1]
        if line.comment_at is None:
            expected.append(" " * len(without_newline) + "\n")
        else:
            expected.append(" " * line.comment_at + line.text[line.comment_at :])
    return "".join(expected)


class HashCommentsPropertyTest(unittest.TestCase):
    """A shell line's prose is the first `#` outside a quote, and nothing else on it."""

    @runs(_shell_lines())
    def test_a_hash_is_a_comment_exactly_where_the_line_puts_one_outside_a_quote(self, lines: list[_Line]) -> None:
        source = "".join(line.text for line in lines)
        result = hash_comments(source)

        self.assertEqual(len(source), len(result), f"length changed for {source!r}")
        self.assertEqual(_expected_hash_comments(lines), result, f"the comments read from {source!r}")


def _quoted_hash_documents() -> st.SearchStrategy[str]:
    """A document whose only `#` sits inside a quoted string."""
    body = st.text(alphabet="ab 09", max_size=6)
    return st.builds(lambda text: f'VALUE="{text}#{text}"\n', body)


class HashInsideALiteralPropertyTest(unittest.TestCase):
    """A `#` inside a literal is never prose - the same rule as Kotlin's `//` inside `"https://x"`."""

    @runs(_quoted_hash_documents())
    def test_a_hash_inside_a_literal_is_never_prose(self, source: str) -> None:
        self.assertIn("#", source, "the document has to carry the marker this property is about")
        self.assertNotIn("#", python_prose(source), f"a literal's hash was read as prose in {source!r}")
        self.assertNotIn("#", hash_comments(source), f"a literal's hash was read as a comment in {source!r}")


def _modules() -> st.SearchStrategy[tuple[str, set[str], set[str]]]:
    """One Python module, the markers only its prose carries, and the ones only its code carries."""
    tokens = st.text(alphabet="abcXYZ019 ", min_size=1, max_size=6)
    return st.lists(tokens, min_size=7, max_size=7).map(_module_from)


def _module_from(tokens: list[str]) -> tuple[str, set[str], set[str]]:
    """The module [tokens] spells, with each marker placed in prose or in code on purpose.

    The `DOUBLE` line holds `\"\"\"` inside a one-line string, which is the shape that made a
    delimiter search read code as a docstring. The `CALL` line opens a bracket and puts its argument
    on the next line, which is an operand and not a statement - so it is code too.
    """
    module_doc, comment, function_doc, single, constant, returned, call = tokens
    prose_markers = {f"prose-{module_doc}", f"prose-{comment}", f"prose-{function_doc}"}
    code_markers = {f"code-{single}", f"code-{constant}", f"code-{returned}", f"code-{call}"}
    source = (
        f'"""prose-{module_doc}"""\n'
        f"import os  # prose-{comment}\n"
        f"SINGLE = 'code-{single} # code {single}'\n"
        f'DOUBLE = "see a\\"\\"\\"code-{constant}\\"\\"\\"here"\n'
        f'TRIPLE = """code-{constant}"""\n'
        f'CALL = dedent(\n    """code-{call}"""\n)\n'
        "def run():\n"
        f'    """prose-{function_doc}"""\n'
        f'    return "code-{returned}"  # prose-{comment}\n'
    )
    return source, prose_markers, code_markers


class PythonProsePropertyTest(unittest.TestCase):
    """`python_prose` keeps a module's docstrings and comments and blanks everything else."""

    @runs(_modules())
    def test_it_keeps_every_docstring_and_comment_and_no_code(self, module: tuple[str, set[str], set[str]]) -> None:
        source, prose_markers, code_markers = module
        result = python_prose(source)

        self.assertEqual(len(source), len(result), f"length changed for {source!r}")
        self.assertEqual(source.count("\n"), result.count("\n"), f"a newline moved in {source!r}")
        for marker in prose_markers:
            self.assertIn(marker, result, f"prose marker {marker!r} was lost from {source!r}")
        for marker in code_markers:
            self.assertNotIn(marker, result, f"code marker {marker!r} was read as prose in {source!r}")


if __name__ == "__main__":
    unittest.main()
