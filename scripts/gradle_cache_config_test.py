#!/usr/bin/env python3
"""Tests for the Gradle cache provider of the CI workflows.

The enhanced provider wrote a new cache entry on every main push and the store reached 11 GB;
the basic provider keys on the Gradle build files, so an unchanged main push reuses one entry.
Pull requests stay read-only and the release workflow stays cache-disabled.
"""

from __future__ import annotations

import unittest

from workflow_reader import load_workflow, steps_of

CACHE_JOBS = (
    ("ci.yml", "gradle-gate"),
    ("security.yml", "codeql"),
    ("security-apk.yml", "mobsf"),
)


def gradle_cache_steps() -> list[tuple[str, dict[str, object]]]:
    found: list[tuple[str, dict[str, object]]] = []
    for filename, job in CACHE_JOBS:
        for step in steps_of(load_workflow(filename), job):
            if str(step.get("uses", "")).startswith("gradle/actions/setup-gradle@"):
                found.append((filename, step))
    return found


class GradleCacheConfigTest(unittest.TestCase):
    def test_main_writing_ci_jobs_use_the_basic_provider(self) -> None:
        steps = gradle_cache_steps()
        self.assertEqual(len(steps), len(CACHE_JOBS))
        for filename, step in steps:
            with self.subTest(file=filename):
                self.assertEqual(step["with"]["cache-provider"], "basic")

    def test_pull_requests_stay_read_only(self) -> None:
        for filename, step in gradle_cache_steps():
            with self.subTest(file=filename):
                self.assertEqual(step["with"]["cache-read-only"], "${{ github.ref != 'refs/heads/main' }}")

    def test_release_still_disables_the_cache(self) -> None:
        step = next(
            step
            for step in steps_of(load_workflow("release.yml"), "apk")
            if str(step.get("uses", "")).startswith("gradle/actions/setup-gradle@")
        )
        self.assertIs(step["with"]["cache-disabled"], True)
        self.assertNotIn("cache-provider", step["with"])


if __name__ == "__main__":
    unittest.main()
