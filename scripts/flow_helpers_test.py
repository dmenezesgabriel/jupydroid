"""Tests for flow-helpers.sh - the flow-running helpers every driver shares.

A driver runs one part of a multi-part demo into its evidence directory, runs a flow once per
system theme, and reports what a saved notebook kept. Those helpers were copied by hand into
dozens of scripts; one copy means one behaviour and one place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import json
import os
import pathlib
import subprocess
import tempfile
import unittest

FLOW_HELPERS = pathlib.Path(__file__).parent / "flow-helpers.sh"


class FlowHelpersTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.log = self.root / "log.txt"
        self.log.write_text("")
        self.evidence = self.root / "evidence"
        self.notebook = self.root / "notebook.ipynb"
        self.notebook.write_text(
            json.dumps(
                {
                    "metadata": {"kernelspec": {"name": "stats"}},
                    "cells": [
                        {
                            "outputs": [
                                {"output_type": "stream", "text": ["first\n", "second\n"]},
                                {"output_type": "data", "data": {"text/plain": "count=5"}},
                                {"output_type": "error", "ename": "ModuleNotFoundError", "evalue": "no numpy"},
                            ]
                        }
                    ],
                }
            )
        )

    def run_with_helpers(
        self,
        body: str,
        *,
        run_flow_status: int = 0,
        dump_status: int = 0,
        extra_environment: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = {key: value for key, value in os.environ.items() if key not in {"ANDROID_SERIAL", "MAESTRO_DEVICE"}}
        env.update(
            {
                "LOG": str(self.log),
                "EVIDENCE": str(self.evidence),
                "FLOW": str(self.root / "theme-flow.yaml"),
                "APP": "com.example.app",
                "NOTEBOOK": str(self.notebook),
                "RUN_FLOW_STATUS": str(run_flow_status),
                "DUMP_STATUS": str(dump_status),
                **(extra_environment or {}),
            }
        )
        script = f"""
set -euo pipefail
ADB=adb
. "{FLOW_HELPERS}"
adb() {{
  printf 'adb %s\\n' "$*" >>"$LOG"
  case "$*" in
    *exec-out*) cat "$NOTEBOOK" ;;
  esac
}}
run_flow() {{
  printf 'run_flow %s %s\\n' "$1" "$2" >>"$LOG"
  return "$RUN_FLOW_STATUS"
}}
reset_notebooks() {{ printf 'reset\\n' >>"$LOG"; }}
dump_hierarchy() {{
  printf 'dump %s\\n' "$1" >>"$LOG"
  return "$DUMP_STATUS"
}}
{body}
"""
        return subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True)

    def invocations(self) -> list[str]:
        return self.log.read_text().splitlines()

    def test_run_part_runs_the_flow_into_its_evidence_subdirectory(self) -> None:
        result = self.run_with_helpers('run_part "$EVIDENCE/part1-flow.yaml" part1-one')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            ["run_flow " + str(self.evidence / "part1-flow.yaml") + " " + str(self.evidence / "part1-one")],
            self.invocations(),
        )

    def test_run_part_fails_the_driver_when_the_flow_fails(self) -> None:
        result = self.run_with_helpers('run_part "$EVIDENCE/part1.yaml" part1; echo after', run_flow_status=1)

        self.assertEqual(1, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertEqual(
            ["run_flow " + str(self.evidence / "part1.yaml") + " " + str(self.evidence / "part1")], self.invocations()
        )

    def test_run_part_with_hierarchy_dumps_the_tree_the_flow_left(self) -> None:
        result = self.run_with_helpers('run_part_with_hierarchy "$EVIDENCE/part1.yaml" part1')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "run_flow " + str(self.evidence / "part1.yaml") + " " + str(self.evidence / "part1"),
                "dump " + str(self.evidence / "part1" / "hierarchy.xml"),
            ],
            self.invocations(),
        )

    def test_run_part_with_hierarchy_survives_a_failed_dump(self) -> None:
        result = self.run_with_helpers(
            'run_part_with_hierarchy "$EVIDENCE/part1.yaml" part1; echo after', dump_status=1
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("after\n", result.stdout)

    def test_run_in_theme_sets_night_clears_seeds_and_runs_the_flow(self) -> None:
        result = self.run_with_helpers('seed_theme() { printf "seed\\n" >>"$LOG"; }\nrun_in_theme dark yes seed_theme')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "adb shell cmd uimode night yes",
                "reset",
                "seed",
                "run_flow " + str(self.root / "theme-flow.yaml") + " " + str(self.evidence / "dark"),
            ],
            self.invocations(),
        )
        self.assertEqual("=== dark (uimode night yes) ===\n", result.stdout)

    def test_run_in_theme_without_a_seed_function_runs_the_flow_without_seeding(self) -> None:
        result = self.run_with_helpers("run_in_theme light no")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "adb shell cmd uimode night no",
                "reset",
                "run_flow " + str(self.root / "theme-flow.yaml") + " " + str(self.evidence / "light"),
            ],
            self.invocations(),
        )

    def test_saved_run_prints_the_kernelspec_and_every_output_as_saved(self) -> None:
        result = self.run_with_helpers('saved_run "files/spaces/space-1/home/jupydroid/nb.ipynb"')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            "kernelspec: stats\nfirst\nsecond\n\ncount=5\nModuleNotFoundError: no numpy\n",
            result.stdout,
        )
        self.assertEqual(
            ["adb exec-out run-as com.example.app cat files/spaces/space-1/home/jupydroid/nb.ipynb"],
            self.invocations(),
        )


if __name__ == "__main__":
    unittest.main()
