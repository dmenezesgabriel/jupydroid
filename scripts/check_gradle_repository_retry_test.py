#!/usr/bin/env python3
"""Tests for the replay of a Gradle repository that refuses.

The replay itself starts Gradle and is run as a CI step, never from a commit hook. What is checked
here is everything it decides before it starts a build — the budget read off the shipped
`gradle.properties`, the scenarios that budget produces and the verdict — plus the shipped file
itself, so a reverted budget fails this suite rather than a runner twenty minutes later.
"""

from __future__ import annotations

import unittest

from check_gradle_repository_retry import (
    GRADLE_DEFAULT_INITIAL_BACKOFF_MS,
    GRADLE_DEFAULT_TENTATIVES,
    INITIAL_BACKOFF_PROPERTY,
    MAX_TENTATIVES_PROPERTY,
    PROPERTIES_FILE,
    RepositoryPolicy,
    Scenario,
    ScenarioResult,
    build_report,
    gradle_property,
    read_policy,
    scenarios_for,
)
from refusing_gradle_repository import ResolutionShape


class ShippedPropertiesTest(unittest.TestCase):
    """What the tree ships, so a revert fails here rather than on a runner."""

    def test_the_retry_budget_is_wider_than_gradles_default(self) -> None:
        properties = PROPERTIES_FILE.read_text(encoding="utf-8")
        self.assertEqual(
            gradle_property(properties, MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES),
            7,
            "the default's last attempt leaves 3 s in, and a runner's refusal outlived five at 5 s",
        )
        self.assertEqual(
            gradle_property(properties, INITIAL_BACKOFF_PROPERTY, GRADLE_DEFAULT_INITIAL_BACKOFF_MS),
            5000,
            "seven tentatives at 5 s doubling put the last one 315 s out",
        )


class GradlePropertyTest(unittest.TestCase):
    def test_a_system_prop_line_is_read(self) -> None:
        text = f"systemProp.{MAX_TENTATIVES_PROPERTY}=7\n"
        self.assertEqual(gradle_property(text, MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES), 7)

    def test_an_absent_line_reads_as_gradles_default(self) -> None:
        self.assertEqual(gradle_property("", MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES), 3)

    def test_a_commented_line_does_not_count(self) -> None:
        text = f"# systemProp.{MAX_TENTATIVES_PROPERTY}=9\n"
        self.assertEqual(
            gradle_property(text, MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES),
            GRADLE_DEFAULT_TENTATIVES,
        )


class ScenarioWiringTest(unittest.TestCase):
    def _policy(self, tentatives: int) -> RepositoryPolicy:
        return read_policy(f"systemProp.{MAX_TENTATIVES_PROPERTY}={tentatives}\n")

    def test_both_failing_shapes_are_replayed(self) -> None:
        shapes = {scenario.shape for scenario in scenarios_for(self._policy(5))}
        self.assertEqual(
            shapes,
            set(ResolutionShape),
            "plugin resolution failed as `was not found` and classpath resolution as `Could not GET … 429`",
        )

    def test_the_shipped_scenarios_follow_the_budget(self) -> None:
        shipped = [scenario for scenario in scenarios_for(self._policy(5)) if scenario.expect_success]
        self.assertEqual([scenario.max_tentatives for scenario in shipped], [5, 5])

    def test_the_controls_measure_gradles_own_default(self) -> None:
        controls = [scenario for scenario in scenarios_for(self._policy(5)) if not scenario.expect_success]
        self.assertEqual(len(controls), 2)
        self.assertTrue(all(control.max_tentatives == GRADLE_DEFAULT_TENTATIVES for control in controls))

    def test_every_scenario_needs_a_refusal_or_it_proves_nothing(self) -> None:
        for scenario in scenarios_for(self._policy(5)):
            self.assertGreater(scenario.refusal_window_seconds, 0.0, f"{scenario.name} would never refuse")

    def test_the_scenarios_never_share_a_coordinate(self) -> None:
        probe_names = [scenario.probe_name for scenario in scenarios_for(self._policy(5))]
        self.assertEqual(
            len(set(probe_names)),
            len(probe_names),
            "one coordinate per scenario, or the dependency cache answers the second one",
        )


class AttemptRecordTest(unittest.TestCase):
    def _scenario(self) -> Scenario:
        return scenarios_for(read_policy(""))[0]

    def test_a_result_carries_how_often_the_repository_was_asked(self) -> None:
        self.assertEqual(ScenarioResult(self._scenario(), False, "detail", attempts=5).attempts, 5)

    def test_the_report_names_the_attempts_so_a_failure_is_readable(self) -> None:
        result = ScenarioResult(self._scenario(), False, "detail", attempts=3)
        reported = build_report(read_policy(""), [result])["scenarios"][0]
        self.assertEqual(reported["attempts"], 3)

    def test_the_report_names_the_spacing_so_a_budget_is_readable(self) -> None:
        result = ScenarioResult(self._scenario(), False, "detail", attempts=3, arrival_offsets=(0.0, 1.0, 3.0))
        reported = build_report(read_policy(""), [result])["scenarios"][0]
        self.assertEqual(reported["arrival_offsets"], [0.0, 1.0, 3.0])
        self.assertEqual(result.spread_seconds, 3.0)


class ScenarioVerdictTest(unittest.TestCase):
    def _scenarios(self) -> list[Scenario]:
        return scenarios_for(read_policy(f"systemProp.{MAX_TENTATIVES_PROPERTY}=5\n"))

    def test_a_scenario_is_met_only_when_the_build_did_what_it_expected(self) -> None:
        expected_success, expected_failure = self._scenarios()[0], self._scenarios()[2]
        self.assertTrue(ScenarioResult(expected_success, True, "", attempts=4).met)
        self.assertFalse(ScenarioResult(expected_success, False, "").met)
        self.assertTrue(ScenarioResult(expected_failure, False, "").met)
        self.assertFalse(ScenarioResult(expected_failure, True, "").met)

    def test_a_green_build_the_cache_answered_proves_nothing(self) -> None:
        shipped = self._scenarios()[0]
        self.assertFalse(
            ScenarioResult(shipped, True, "", attempts=0).met,
            "a build served entirely from the dependency cache never asked the repository, so it "
            "witnesses no retry at all",
        )
        self.assertFalse(ScenarioResult(shipped, True, "", attempts=GRADLE_DEFAULT_TENTATIVES).met)
        self.assertTrue(ScenarioResult(shipped, True, "", attempts=GRADLE_DEFAULT_TENTATIVES + 1).met)


if __name__ == "__main__":
    unittest.main()
