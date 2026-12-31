#!/usr/bin/env python3
"""Tests for .github/workflows/release-cut.yml's credential preflight.

A missing release App credential pair used to warn and leave the run green, so a release silently
stalled with no red run. The preflight fails closed now; these tests execute its script with the
environment a run without credentials sees, and with a configured pair.
"""

from __future__ import annotations

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

from workflow_reader import load_workflow


def preflight_run_script() -> str:
    """Returns the shell body of the workflow's App credentials preflight step."""
    steps = load_workflow("release-cut.yml")["jobs"]["cut"]["steps"]
    for step in steps:
        if step.get("id") == "preflight":
            return str(step["run"])
    raise AssertionError("release-cut.yml has no preflight step")


class ReleaseCutPreflightTest(unittest.TestCase):
    def run_preflight(self, client_id: str, private_key: str) -> tuple[int, str, str, str]:
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory) / "github-output.txt"
            environment = {
                "PATH": os.environ.get("PATH", ""),
                "GITHUB_OUTPUT": str(output),
                "APP_CLIENT_ID": client_id,
                "APP_PRIVATE_KEY": private_key,
            }
            done = subprocess.run(  # noqa: S603 - literal argv of bash and the workflow's own step body
                ["bash", "-c", preflight_run_script()],  # noqa: S607 - bash is the PATH's own
                env=environment,
                capture_output=True,
                text=True,
                check=False,
            )
            written = output.read_text(encoding="utf-8") if output.exists() else ""
            return done.returncode, done.stdout, done.stderr, written

    def test_missing_credentials_fail_the_step_with_an_error(self) -> None:
        for client_id, private_key in [("", ""), ("client-id", ""), ("", "private-key")]:
            with self.subTest(client_id=client_id, private_key=private_key):
                status, stdout, stderr, written = self.run_preflight(client_id, private_key)
                self.assertNotEqual(status, 0, "missing credentials must not finish green")
                self.assertIn("::error::", stdout + stderr)
                self.assertNotIn("configured=true", written)

    def test_present_credentials_report_configured(self) -> None:
        status, stdout, stderr, written = self.run_preflight("client-id", "private-key")
        self.assertEqual((status, stdout, stderr), (0, "", ""))
        self.assertEqual(written, "configured=true\n")


if __name__ == "__main__":
    unittest.main()
