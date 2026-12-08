#!/usr/bin/env python3
"""Tests for the gate's single Gradle invocation, scripts/gradle-gate.

The script's job is the two flags a person would otherwise have to remember: `--continue`, so one run
reports every failing group, and `--max-workers` at half the machine's cores, so a shared host keeps the
other half (AGENTS.md's host rules). Both are asserted through a fake `gradlew-jbr` beside a copy of the
script, which records the argv it was handed.
"""

from __future__ import annotations

import pathlib
import shutil
import subprocess
import tempfile
import unittest

SCRIPTS = pathlib.Path(__file__).resolve().parent


class GradleGateTest(unittest.TestCase):
    def invoked_with(self, *tasks: str) -> list[str]:
        """The argv the copy hands `gradlew-jbr`, when asked to run [tasks]."""
        directory = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, directory, True)
        root = pathlib.Path(directory)
        shutil.copy(SCRIPTS / "gradle-gate", root / "gradle-gate")
        recorder = root / "gradlew-jbr"
        recorder.write_text('#!/usr/bin/env bash\nprintf "%s\\n" "${@}" > "$(dirname "${BASH_SOURCE[0]}")/argv"\n')
        recorder.chmod(0o755)
        done = subprocess.run(["bash", str(root / "gradle-gate"), *tasks], capture_output=True, text=True, check=False)
        self.assertEqual(0, done.returncode, done.stderr)
        return (root / "argv").read_text().splitlines()

    def test_the_caller_s_tasks_are_passed_through_in_order(self):
        argv = self.invoked_with(":app:cpd", ":app:lintDebug")
        self.assertEqual([":app:cpd", ":app:lintDebug"], argv[-2:])

    def test_one_run_reports_every_failing_group(self):
        self.assertIn("--continue", self.invoked_with(":app:cpd"))

    def test_the_workers_are_half_the_machines_logical_cores(self):
        cores = int(subprocess.run(["nproc"], capture_output=True, text=True, check=True).stdout.strip())
        argv = self.invoked_with(":app:cpd")
        workers = [token for token in argv if token.startswith("--max-workers=")]
        self.assertEqual([f"--max-workers={max(1, cores // 2)}"], workers)


if __name__ == "__main__":
    unittest.main()
