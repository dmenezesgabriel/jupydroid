#!/usr/bin/env python3
"""Pins `check_file_line_length.py`'s verdict: what a line is, and what the gate refuses.

The red case is the gate this one replaces. It counted non-blank lines with `awk 'NF'`, so the
six files the working agreement's rule named read 529, 513, 512, 511, 503 and 502 physical lines
against 477, 496, 476, 488, 500 and 483 non-blank, and every one of them passed.
"""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from check_file_line_length import (
    MAXIMUM_LINES,
    main,
    offences,
    physical_line_count,
)


def written(directory: pathlib.Path, name: str, body: bytes) -> str:
    """`body` in a file called `name` under `directory`, named as the hook names it."""
    path = directory / name
    path.write_bytes(body)
    return str(path)


def lines(count: int) -> bytes:
    """`count` non-blank Kotlin lines, each its own physical line."""
    return b"".join(f"val line{index} = {index}\n".encode() for index in range(count))


class PhysicalLineCountTest(unittest.TestCase):
    def test_a_blank_line_is_a_physical_line(self) -> None:
        self.assertEqual(3, physical_line_count(b"val first = 1\n\nval second = 2\n"))

    def test_a_last_line_with_no_newline_is_counted(self) -> None:
        self.assertEqual(2, physical_line_count(b"val first = 1\nval second = 2"))

    def test_an_empty_file_has_no_lines(self) -> None:
        self.assertEqual(0, physical_line_count(b""))

    def test_a_carriage_return_break_is_one_line(self) -> None:
        self.assertEqual(2, physical_line_count(b"val first = 1\r\nval second = 2\r\n"))


class OffencesTest(unittest.TestCase):
    def setUp(self) -> None:
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = pathlib.Path(self.directory.name)

    def test_a_file_at_the_limit_passes(self) -> None:
        self.assertEqual([], offences([written(self.root, "within.kt", lines(MAXIMUM_LINES))]))

    def test_a_file_one_line_over_the_limit_is_named_with_its_count(self) -> None:
        path = written(self.root, "over.kt", lines(MAXIMUM_LINES + 1))
        found = offences([path])
        self.assertEqual(1, len(found), f"one message per offending file, got {found!r}")
        self.assertIn(path, found[0])
        self.assertIn(f"has {MAXIMUM_LINES + 1} physical lines", found[0])
        self.assertIn(f"limit {MAXIMUM_LINES}", found[0])

    def test_a_blank_line_counts_against_the_limit(self) -> None:
        body = lines(480) + b"\n" * 21
        self.assertEqual(501, physical_line_count(body))
        found = offences([written(self.root, "padded.kt", body)])
        self.assertEqual(1, len(found), f"a 501-line file of 480 non-blank lines passed: {found!r}")
        self.assertIn("has 501 physical lines", found[0])

    def test_a_path_the_commit_does_not_add_is_skipped(self) -> None:
        self.assertEqual([], offences([str(self.root / "deleted.kt")]))


class MainTest(unittest.TestCase):
    def setUp(self) -> None:
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        self.root = pathlib.Path(self.directory.name)

    def run_gate(self, paths: list[str]) -> tuple[int, str]:
        """The gate's exit code and what it wrote to stderr, as the hook sees them."""
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = main(paths)
        return code, stderr.getvalue()

    def test_a_compliant_run_exits_0_and_says_nothing(self) -> None:
        code, stderr = self.run_gate([written(self.root, "within.kt", lines(MAXIMUM_LINES))])
        self.assertEqual((0, ""), (code, stderr))

    def test_an_offending_run_exits_1_and_names_only_the_offender(self) -> None:
        over = written(self.root, "over.kt", lines(MAXIMUM_LINES + 1))
        within = written(self.root, "within.kt", lines(MAXIMUM_LINES))
        code, stderr = self.run_gate([within, over])
        self.assertEqual(1, code)
        self.assertIn(over, stderr)
        self.assertNotIn(within, stderr)


if __name__ == "__main__":
    unittest.main()
