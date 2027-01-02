#!/usr/bin/env python3
"""Tests for the split security workflows: required scanners stay in security.yml, image/APK scans are path-filtered.

grype and MobSF are not required checks in the branch ruleset, so their main-push runs move to
security-images.yml and security-apk.yml with path filters on the files each job reads. Each test
reads the workflows and holds them to that split, the pins, and default-deny permissions.
"""

from __future__ import annotations

import unittest
from pathlib import Path
from typing import Any

from workflow_reader import FULL_SHA, load_workflow, triggers_of, used_actions

REPO = Path(__file__).resolve().parent.parent

GRYPE_PATHS = [
    "tools/rootfs/**",
    ".github/workflows/security-images.yml",
]
MOBSF_PATHS = [
    "app/**",
    "extension-api/**",
    "extensions/**",
    "detekt-rules/**",
    "call-graph/**",
    "gradle/**",
    "tools/**",
    "config/**",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradlew",
    "gradlew.bat",
    "*gradle.lockfile",
    "**/*gradle.lockfile",
    "LICENSE",
    "NOTICE",
    "THIRD_PARTY.md",
    "SOURCE_OFFER.md",
    "scripts/mobsf_scan.py",
    "pyproject.toml",
    "uv.lock",
    ".python-version",
    ".github/workflows/security-apk.yml",
]


def workflow(name: str) -> dict[Any, Any]:
    return load_workflow(name)


def push_paths(name: str) -> list[str]:
    return list(triggers_of(workflow(name))["push"]["paths"])


class RequiredChecksStayTest(unittest.TestCase):
    def test_security_yml_keeps_only_the_required_scanners_and_codeql(self) -> None:
        jobs = workflow("security.yml")["jobs"]
        self.assertEqual(sorted(jobs), ["codeql", "security"])

    def test_security_yml_still_has_its_pull_request_push_weekly_and_dispatch_triggers(self) -> None:
        triggers = triggers_of(workflow("security.yml"))
        self.assertEqual(triggers["push"]["branches"], ["main"])
        self.assertIn("pull_request", triggers)
        self.assertIn("schedule", triggers)
        self.assertIn("workflow_dispatch", triggers)
        for trigger in triggers.values():
            if isinstance(trigger, dict):
                self.assertNotIn("paths", trigger, "wrapping security.yml in a path filter deadlocks required checks")


class SplitScanWorkflowTest(unittest.TestCase):
    def assert_split_workflow(
        self,
        name: str,
        job: str,
        expected_paths: list[str],
    ) -> dict[str, Any]:
        loaded = workflow(name)
        triggers = triggers_of(loaded)
        self.assertEqual(triggers["push"]["branches"], ["main"])
        self.assertEqual(push_paths(name), expected_paths)
        self.assertIn("schedule", triggers)
        self.assertIn("workflow_dispatch", triggers)
        self.assertNotIn("pull_request", triggers)
        self.assertEqual(loaded["permissions"], {})
        job_data = loaded["jobs"][job]
        self.assertEqual(job_data["permissions"], {"contents": "read"})
        return job_data

    def test_grype_runs_only_for_rootfs_inputs_on_main_and_on_schedule_or_dispatch(self) -> None:
        job = self.assert_split_workflow("security-images.yml", "grype", GRYPE_PATHS)
        self.assertRegex(
            str(job["uses"]),
            r"^dmenezesgabriel/reusable-actions/\.github/workflows/security-container\.yml@[0-9a-f]{40}$",
        )
        self.assertEqual(job["with"]["context"], "tools/rootfs")
        self.assertEqual(job["with"]["dockerfile"], "tools/rootfs/Dockerfile")
        self.assertIs(job["with"]["db_cache"], False)

    def test_the_required_security_job_keeps_opengrep_non_blocking(self) -> None:
        job = workflow("security.yml")["jobs"]["security"]
        self.assertIs(job["with"]["opengrep_error"], False)

    def test_both_osv_configs_use_effective_until(self) -> None:
        for relative in ("osv-scanner.toml", "tools/rootfs/osv-scanner.toml"):
            text = (REPO / relative).read_text(encoding="utf-8")
            with self.subTest(file=relative):
                self.assertIn("effectiveUntil =", text)
                self.assertNotIn("ignoreUntil", text)

    def test_mobsf_runs_only_for_apk_inputs_on_main_and_on_schedule_or_dispatch(self) -> None:
        job = self.assert_split_workflow("security-apk.yml", "mobsf", MOBSF_PATHS)
        self.assertIsInstance(job["timeout-minutes"], int)
        self.assertIn("sha256:", job["env"]["MOBSF_IMAGE"])

    def test_split_workflows_pin_every_action_to_a_full_sha(self) -> None:
        for name in ("security-images.yml", "security-apk.yml", "security.yml"):
            unpinned = [ref for ref in used_actions(workflow(name)) if not FULL_SHA.search(ref)]
            self.assertEqual(unpinned, [], f"{name}: expected owner/repo@<40 hex sha>, got {unpinned!r}")


if __name__ == "__main__":
    unittest.main()
