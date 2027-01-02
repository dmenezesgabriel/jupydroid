"""Tests for reporting-helpers.sh - the reporting every driver shares.

A driver ends with a message, writes a line to its evidence log, and records a command's output as
evidence. Those three behaviours were copied by hand into more than a hundred scripts; one copy
means one behaviour and one place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

REPORTING_HELPERS = pathlib.Path(__file__).parent / "reporting-helpers.sh"


class ReportingHelpersTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.log = pathlib.Path(self.tmp.name) / "evidence.txt"

    def run_with_helper(self, body: str) -> subprocess.CompletedProcess[str]:
        env = {**os.environ, "LOG": str(self.log)}
        return subprocess.run(
            ["bash", "-c", f'. "{REPORTING_HELPERS}"; {body}'],
            env=env,
            capture_output=True,
            text=True,
        )

    def test_fail_prints_its_message_to_stderr_and_exits_one(self) -> None:
        result = self.run_with_helper('fail "the notebook is missing"')

        self.assertEqual(1, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertEqual("the notebook is missing\n", result.stderr)

    def test_fail_joins_every_message_argument(self) -> None:
        result = self.run_with_helper('fail "the notebook" "is missing"')

        self.assertEqual(1, result.returncode)
        self.assertEqual("the notebook is missing\n", result.stderr)

    def test_record_echoes_the_line_and_appends_it_to_the_file(self) -> None:
        result = self.run_with_helper('record "$LOG" "first line"; record "$LOG" "second line"')

        self.assertEqual(0, result.returncode)
        self.assertEqual("first line\nsecond line\n", result.stdout)
        self.assertEqual("first line\nsecond line\n", self.log.read_text())

    def test_capture_writes_the_label_the_output_and_the_exit_status(self) -> None:
        result = self.run_with_helper('capture "$LOG" "the device" printf "%s\\n" "hello world"')

        self.assertEqual(0, result.returncode)
        self.assertEqual("# the device\nhello world\n(exit 0)\n\n", self.log.read_text())

    def test_capture_records_a_failing_command_and_stderr_without_ending_the_run(self) -> None:
        result = self.run_with_helper('capture "$LOG" "missing" sh -c "echo no such file >&2; exit 7"; echo after')

        self.assertEqual(0, result.returncode)
        self.assertEqual("after\n", result.stdout)
        self.assertEqual("# missing\nno such file\n(exit 7)\n\n", self.log.read_text())


if __name__ == "__main__":
    unittest.main()
