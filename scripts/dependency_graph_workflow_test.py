#!/usr/bin/env python3
"""Tests for .github/workflows/dependency-graph.yml, which submits Gradle's resolved dependencies to GitHub.

The job holds `contents: write`, the one write scope in the repository's CI-side workflows, so each test
reads the workflow and holds it to a rule whose breaking widens that token or lets a pull request reach it
without a red run (ADR-0238).
"""

from __future__ import annotations

import re
import unittest
from typing import Any

from workflow_reader import FULL_SHA, WORKFLOWS_DIRECTORY, Job, Step, load_workflow, steps_of, triggers_of, used_actions

SUBMISSION_ACTION = "gradle/actions/dependency-submission@"
WORKFLOW_FILE = "dependency-graph.yml"


def graph_workflow() -> dict[Any, Any]:
    return load_workflow(WORKFLOW_FILE)


def submit_job() -> Job:
    jobs: dict[str, Job] = graph_workflow()["jobs"]
    return jobs["submit"]


def step_using(prefix: str) -> Step:
    for step in steps_of(graph_workflow(), "submit"):
        if str(step.get("uses", "")).startswith(prefix):
            return step
    raise AssertionError(f"job 'submit' has no step using {prefix!r}")


class TriggersTest(unittest.TestCase):
    def test_it_runs_on_a_push_to_main_and_by_hand_and_on_no_pull_request(self) -> None:
        triggers = triggers_of(graph_workflow())
        self.assertEqual(triggers["push"]["branches"], ["main"])
        self.assertIn("workflow_dispatch", triggers)
        self.assertNotIn("pull_request", triggers)
        self.assertNotIn("pull_request_target", triggers)

    def test_a_newer_push_replaces_a_run_still_going(self) -> None:
        concurrency = graph_workflow()["concurrency"]
        self.assertIn("github.ref", concurrency["group"])
        self.assertIs(concurrency["cancel-in-progress"], True)


class TokenScopeTest(unittest.TestCase):
    def test_the_workflow_denies_by_default_and_the_job_asks_for_contents_write_alone(self) -> None:
        self.assertEqual(graph_workflow()["permissions"], {})
        self.assertEqual(submit_job()["permissions"], {"contents": "write"})

    def test_the_workflow_is_one_job_with_a_timeout(self) -> None:
        self.assertEqual(sorted(graph_workflow()["jobs"]), ["submit"])
        self.assertIsInstance(submit_job()["timeout-minutes"], int)

    def test_checkout_keeps_no_credentials(self) -> None:
        self.assertIs(step_using("actions/checkout@")["with"]["persist-credentials"], False)

    def test_the_submission_reads_no_cache_and_writes_none(self) -> None:
        self.assertIs(step_using(SUBMISSION_ACTION)["with"]["cache-disabled"], True)

    def test_no_script_runs_in_the_job_that_holds_the_write_token(self) -> None:
        scripts = [step for step in steps_of(graph_workflow(), "submit") if "run" in step]
        self.assertEqual(scripts, [])


class PinTest(unittest.TestCase):
    def test_every_action_is_pinned_to_a_full_sha(self) -> None:
        unpinned = [reference for reference in used_actions(graph_workflow()) if not FULL_SHA.search(reference)]
        self.assertEqual(unpinned, [], f"expected owner/repo@<40 hex sha>, got {unpinned!r}")

    def test_the_submission_pin_names_its_release_for_dependabot_to_move(self) -> None:
        text = (WORKFLOWS_DIRECTORY / WORKFLOW_FILE).read_text(encoding="utf-8")
        pinned = re.search(rf"uses: {re.escape(SUBMISSION_ACTION)}[0-9a-f]{{40}} # v\d+\.\d+\.\d+$", text, re.MULTILINE)
        self.assertIsNotNone(pinned, "expected `uses: gradle/actions/dependency-submission@<sha> # vX.Y.Z`")

    def test_the_java_toolchain_is_the_one_every_gradle_workflow_uses(self) -> None:
        setup = step_using("actions/setup-java@")
        self.assertEqual(setup["with"], {"distribution": "temurin", "java-version": "25"})


if __name__ == "__main__":
    unittest.main()
