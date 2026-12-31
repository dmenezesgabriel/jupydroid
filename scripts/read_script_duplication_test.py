#!/usr/bin/env python3
"""What the script duplication census counts, and how it names each copy."""

from __future__ import annotations

import io
import subprocess
import tempfile
import unittest
from pathlib import Path

from read_script_duplication import (
    duplicates_in,
    functions_in,
    render,
    run,
    tracked_shell_files,
)

_TREES: list[tempfile.TemporaryDirectory[str]] = []


def _tree(files: dict[str, str]) -> Path:
    """A temporary directory holding [files], keyed by their relative paths."""
    directory = tempfile.TemporaryDirectory()
    _TREES.append(directory)
    root = Path(directory.name)
    for name, body in files.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")
    return root


def tearDownModule() -> None:
    for directory in _TREES:
        directory.cleanup()
    _TREES.clear()


class FunctionsInTest(unittest.TestCase):
    """Which top-level shell functions a file defines, and where each one ends."""

    def test_a_plain_function_reports_its_name_and_lines(self):
        source = "#!/usr/bin/env bash\ncapture() {\n  echo hi\n}\nafter=1\n"

        functions = functions_in(source, "x.sh")

        self.assertEqual(1, len(functions))
        self.assertEqual("capture", functions[0].name)
        self.assertEqual("x.sh", functions[0].file)
        self.assertEqual((2, 4), (functions[0].start_line, functions[0].end_line))
        self.assertEqual(3, functions[0].line_count)
        self.assertEqual("echo hi", functions[0].body)

    def test_a_brace_on_the_next_line_still_opens_the_body(self):
        source = "helper()\n{\n  echo one\n}\n"

        functions = functions_in(source, "x.sh")

        self.assertEqual(1, len(functions))
        self.assertEqual((1, 4), (functions[0].start_line, functions[0].end_line))

    def test_the_function_keyword_and_parentheses_are_both_accepted(self):
        source = "function one { echo 1; }\nfunction two() {\n  echo 2\n}\n"

        names = [function.name for function in functions_in(source, "x.sh")]

        self.assertEqual(["one", "two"], names)

    def test_braces_inside_quotes_and_heredocs_do_not_close_the_function(self):
        source = (
            "count() {\n"
            '  if [ "$1" = "}" ]; then\n'
            "    echo '}'\n"
            "  fi\n"
            "  cat <<'DONE'\n"
            "}\n"
            "DONE\n"
            '  echo "${#list[@]}"\n'
            "}\n"
            "next() { :; }\n"
        )

        functions = functions_in(source, "x.sh")

        self.assertEqual(["count", "next"], [function.name for function in functions])
        self.assertEqual((1, 9), (functions[0].start_line, functions[0].end_line))

    def test_a_here_string_does_not_swallow_the_lines_after_it(self):
        source = 'check() {\n  grep -q "x" <<<"$1" || {\n    exit 1\n  }\n  echo ok\n}\nnext() { :; }\n'

        functions = functions_in(source, "x.sh")

        self.assertEqual(["check", "next"], [function.name for function in functions])
        self.assertEqual((1, 6), (functions[0].start_line, functions[0].end_line))

    def test_a_single_line_function_is_one_line(self):
        functions = functions_in('fail() { echo "$1" >&2; exit 1; }\n', "x.sh")

        self.assertEqual(1, functions[0].line_count)
        self.assertEqual('echo "$1" >&2; exit 1;', functions[0].body)

    def test_an_unclosed_function_names_itself_and_the_file(self):
        with self.assertRaisesRegex(ValueError, "broken.*x.sh|broken"):
            functions_in("broken() {\n  echo one\n", "x.sh")


class DuplicatesInTest(unittest.TestCase):
    """Names defined in two or more files, and whether their bodies agree."""

    def test_the_same_body_in_two_files_is_one_identical_duplicate(self):
        root = _tree(
            {
                "scripts/a.sh": 'fail() { echo "$1" >&2; exit 1; }\n',
                "scripts/b.sh": 'fail() { echo "$1" >&2; exit 1; }\n',
            }
        )

        duplicates = duplicates_in([root / "scripts/a.sh", root / "scripts/b.sh"], root)

        self.assertEqual(1, len(duplicates))
        self.assertEqual("fail", duplicates[0].name)
        self.assertEqual(2, len(duplicates[0].copies))
        self.assertEqual(2, duplicates[0].line_count)
        self.assertTrue(duplicates[0].identical)
        self.assertEqual(["scripts/a.sh", "scripts/b.sh"], [copy.file for copy in duplicates[0].copies])

    def test_different_bodies_under_one_name_are_reported_as_divergent(self):
        root = _tree(
            {
                "scripts/a.sh": "capture() {\n  echo one\n}\n",
                "scripts/b.sh": "capture() {\n  echo two\n}\n",
            }
        )

        duplicates = duplicates_in([root / "scripts/a.sh", root / "scripts/b.sh"], root)

        self.assertEqual(1, len(duplicates))
        self.assertFalse(duplicates[0].identical)
        self.assertEqual(6, duplicates[0].line_count)

    def test_a_name_defined_in_one_file_is_not_a_duplicate(self):
        root = _tree({"scripts/a.sh": "only_here() { echo one; }\n"})

        self.assertEqual([], duplicates_in([root / "scripts/a.sh"], root))

    def test_a_name_defined_twice_in_one_file_alone_is_not_a_duplicate(self):
        root = _tree({"scripts/a.sh": "same() { echo one; }\nsame() { echo two; }\n"})

        self.assertEqual([], duplicates_in([root / "scripts/a.sh"], root))


class RenderTest(unittest.TestCase):
    """The census prints the summary and every copy it counted."""

    def test_the_summary_counts_names_copies_lines_and_agreement(self):
        root = _tree(
            {
                "scripts/a.sh": "fail() { echo x; }\nagree() {\n  echo same\n}\n",
                "scripts/b.sh": "fail() { echo y; }\nagree() {\n  echo same\n}\n",
            }
        )
        duplicates = duplicates_in([root / "scripts/a.sh", root / "scripts/b.sh"], root)

        printed = render(duplicates)

        self.assertIn("names over 2+ files: 2", printed)
        self.assertIn("copies: 4", printed)
        self.assertIn("lines in copies: 8", printed)
        self.assertIn("identical bodies: 1", printed)
        self.assertIn("divergent bodies: 1", printed)

    def test_each_copy_is_named_by_file_and_line_range(self):
        root = _tree(
            {
                "scripts/a.sh": "fail() {\n  exit 1\n}\n",
                "scripts/b.sh": "\nfail() {\n  exit 1\n}\n",
            }
        )
        duplicates = duplicates_in([root / "scripts/a.sh", root / "scripts/b.sh"], root)

        printed = render(duplicates)

        self.assertIn("fail: 2 copies, 6 lines, identical", printed)
        self.assertIn("scripts/a.sh:1-3", printed)
        self.assertIn("scripts/b.sh:2-4", printed)


class RunTest(unittest.TestCase):
    """The command reports a census for explicit files and refuses to read none."""

    def test_explicit_files_are_rendered_and_exit_zero(self):
        root = _tree(
            {
                "scripts/a.sh": "fail() { exit 1; }\n",
                "scripts/b.sh": "fail() { exit 1; }\n",
            }
        )
        out, errors = io.StringIO(), io.StringIO()

        status = run(root, out, errors, paths=[root / "scripts/a.sh", root / "scripts/b.sh"])

        self.assertEqual(0, status)
        self.assertIn("names over 2+ files: 1", out.getvalue())
        self.assertEqual("", errors.getvalue())

    def test_no_shell_files_is_an_error_not_a_zero(self):
        root = _tree({})
        out, errors = io.StringIO(), io.StringIO()

        status = run(root, out, errors, paths=[])

        self.assertEqual(1, status)
        self.assertIn("no shell files", errors.getvalue())


class TrackedShellFilesTest(unittest.TestCase):
    """The default scope is tracked shell scripts, never untracked scratch ones."""

    def test_only_tracked_shell_scripts_are_listed(self):
        root = _tree(
            {
                "scripts/tracked.sh": "one() { :; }\n",
                "scripts/untracked.sh": "two() { :; }\n",
                "scripts/not-shell.py": "print('x')\n",
                "README.md": "notes\n",
            }
        )
        subprocess.run(["git", "init", "-q"], cwd=root, check=True)
        subprocess.run(["git", "add", "scripts/tracked.sh"], cwd=root, check=True)

        listed = tracked_shell_files(root)

        self.assertEqual([Path("scripts/tracked.sh")], listed)


if __name__ == "__main__":
    unittest.main()
