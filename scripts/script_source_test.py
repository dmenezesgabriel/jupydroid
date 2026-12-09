"""Tests for script_source.py."""

from __future__ import annotations

import tracemalloc
import unittest

from script_source import hash_comments, python_prose

#: A unit of Python with the two shapes a gate has to tell apart: docstrings it reads and code it does
#: not. Repeated to a megabyte by [ProseCostTest], so the figure is a file's, not a fixture's.
_PYTHON_UNIT = '''"""One module's docstring, which is where a script explains itself.

It names a path and a reason, and it is long enough to be worth reading.
"""
import os  # a comment

def run(value):
    """A function docstring."""
    return os.path.join(value, "x")  # trailing
'''


class HashCommentsTest(unittest.TestCase):
    """What a `#` comment is in a shell or Python file, and what merely looks like one."""

    def test_a_comment_is_kept(self):
        self.assertEqual("# lands in Step 8\n", hash_comments("# lands in Step 8\n"))

    def test_code_is_blanked_and_the_comment_after_it_is_not(self):
        self.assertEqual(" " * 16 + "# why\n", hash_comments("OUT=evidence/x  # why\n"))

    def test_a_hash_inside_a_double_quoted_string_is_not_a_comment(self):
        source = 'echo "# not a comment"\n'
        self.assertEqual(" " * (len(source) - 1) + "\n", hash_comments(source))

    def test_a_hash_inside_a_single_quoted_string_is_not_a_comment(self):
        source = "echo '# not a comment'\n"
        self.assertEqual(" " * (len(source) - 1) + "\n", hash_comments(source))

    def test_a_shebang_is_a_comment_like_any_other(self):
        self.assertEqual("#!/bin/sh\n", hash_comments("#!/bin/sh\n"))

    def test_line_numbers_survive(self):
        """A gate reports the line it found, so the result is the same length as the source."""
        source = 'a=1\necho "#"\n# three\n'
        self.assertEqual(3, hash_comments(source).count("\n"))
        self.assertEqual("# three", hash_comments(source).splitlines()[2].strip())

    def test_an_escaped_quote_does_not_open_a_string(self):
        self.assertEqual(" " * 8 + "# real\n", hash_comments('echo \\" # real\n'))

    def test_a_parameter_expansion_hash_is_not_a_comment(self):
        """`${#list[@]}` is a length, and `$#` is the argument count."""
        for source in ("n=${#list[@]}\n", "echo $#\n"):
            with self.subTest(source=source):
                self.assertEqual(" " * (len(source) - 1) + "\n", hash_comments(source))


class PythonProseTest(unittest.TestCase):
    """A docstring is where a script explains itself, so a gate that skips it reads nothing.

    `tools/rootfs/jupydroid_kernel.py` cites four paths into the evidence tree from its module
    docstring and none from a `#` comment, and this gate reported it clean.
    """

    def test_a_module_docstring_is_prose(self):
        self.assertIn("a pointer", python_prose('"""See a pointer."""\nx = 1\n'))

    def test_code_outside_a_docstring_is_blanked(self):
        self.assertNotIn("evidence", python_prose('PATH = "evidence/p1"\n'))

    def test_a_hash_comment_is_still_prose(self):
        self.assertIn("# why", python_prose("x = 1  # why\n"))

    def test_line_numbers_survive(self):
        source = 'x = 1\n"""two\nthree"""\n'
        self.assertEqual(3, python_prose(source).count("\n"))
        self.assertIn("three", python_prose(source).splitlines()[2])

    def test_a_docstring_delimiter_inside_a_quoted_string_is_not_prose(self):
        """Python's syntax, read by Python's tokenizer: the quotes belong to the one-line string."""
        source = 's = \'he wrote """x""" here\'\nDATA = """body"""\n'

        prose = python_prose(source)

        self.assertNotIn("x", prose)
        self.assertNotIn("body", prose)

    def test_a_triple_quoted_argument_to_a_call_is_not_prose(self):
        """An operand inside brackets is code, even when the line that opened the bracket ended."""
        source = 'text = dedent(\n    """body"""\n)\n'

        self.assertNotIn("body", python_prose(source))

    def test_a_file_that_ends_inside_a_string_still_keeps_its_comments(self):
        """A file mid-edit is read for what the tokenizer could name before it stopped."""
        self.assertIn("# why", python_prose('# why\nx = """open\n'))


class ProseCostTest(unittest.TestCase):
    """Reading one megabyte of Python costs bytes, not time, and that is what this bounds.

    `check_doc_citations.py` runs this scanner over every script on every commit, so its cost is the
    commit's. The spans were once a set of every character index inside a docstring - 657k ints for
    1 MiB - and a byte count is the property that shows it: 70.5 MB at peak against 6.1 MB for sorted
    ranges, on a figure that does not move with the host's load the way a clock does (AGENTS.md's
    host rules), which is why this is not a timing assertion.
    """

    def test_a_megabyte_of_python_is_prosed_without_holding_its_every_index(self):
        source = _PYTHON_UNIT * (1048576 // len(_PYTHON_UNIT) + 1)
        tracemalloc.start()
        try:
            python_prose(source)
            peak = tracemalloc.get_traced_memory()[1]
        finally:
            tracemalloc.stop()
        self.assertLess(peak, 16 * 1024 * 1024, f"{peak} bytes at peak for {len(source)} characters")


if __name__ == "__main__":
    unittest.main()
