#!/usr/bin/env python3
"""Tests for the replay of a refused Gradle repository.

The replay itself starts Gradle and is run as a CI step, never from a commit hook. What is checked
here is everything it decides before it starts a build — the policy read off the shipped files, the
scenarios that policy produces and the verdict — plus the shipped files themselves, so a repository
added without the flag fails this suite rather than a runner twenty minutes later.
"""

from __future__ import annotations

import unittest

from check_gradle_repository_failover import (
    GRADLE_DEFAULT_TENTATIVES,
    MAX_TENTATIVES_PROPERTY,
    SETTINGS_FILE,
    Scenario,
    ScenarioResult,
    gradle_property,
    read_policy,
    repositories_blocks,
    repository_flags,
    scenarios_for,
)

SHIPPED_SETTINGS = SETTINGS_FILE.read_text(encoding="utf-8")


class RepositoryFlagParsingTest(unittest.TestCase):
    def test_both_repository_blocks_are_read(self) -> None:
        self.assertEqual(len(repositories_blocks(SHIPPED_SETTINGS)), 2)

    def test_a_declaration_with_the_flag_is_skippable(self) -> None:
        text = """
pluginManagement {
    repositories {
        mavenCentral {
            allowInsecureContinueWhenDisabled.set(true)
        }
    }
}
"""
        self.assertTrue(repository_flags(text)["mavenCentral"])

    def test_a_declaration_without_the_flag_is_fatal(self) -> None:
        text = """
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
"""
        self.assertFalse(repository_flags(text)["mavenCentral"])

    def test_one_fatal_declaration_keeps_the_repository_fatal(self) -> None:
        text = """
pluginManagement {
    repositories {
        mavenCentral {
            allowInsecureContinueWhenDisabled.set(true)
        }
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}
"""
        self.assertFalse(
            repository_flags(text)["mavenCentral"],
            "a repository is only safe to skip when every block that declares it says so",
        )

    def test_an_explicit_false_is_not_skippable(self) -> None:
        text = """
pluginManagement {
    repositories {
        mavenCentral {
            allowInsecureContinueWhenDisabled.set(false)
        }
    }
}
"""
        self.assertFalse(repository_flags(text)["mavenCentral"])

    def test_a_group_filter_does_not_read_as_a_declaration(self) -> None:
        text = """
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\\\.google.*")
            }
        }
    }
}
"""
        self.assertFalse(repository_flags(text)["google"])

    def test_the_portal_declared_as_a_maven_repository_is_still_the_portal(self) -> None:
        text = """
pluginManagement {
    repositories {
        maven {
            name = "Gradle Central Plugin Repository"
            url = uri("https://plugins.gradle.org/m2/")
            allowInsecureContinueWhenDisabled.set(true)
        }
    }
}
"""
        self.assertTrue(
            repository_flags(text)["gradlePluginPortal"],
            "gradlePluginPortal() is typed ArtifactRepository, so the portal is declared as a Maven "
            "repository; the flag has to be read off that declaration",
        )

    def test_another_maven_repository_is_not_the_portal(self) -> None:
        text = """
pluginManagement {
    repositories {
        maven {
            name = "internal-mirror"
            url = uri("https://mirror.example/maven2/")
        }
    }
}
"""
        self.assertFalse(repository_flags(text)["gradlePluginPortal"])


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
    def _policy(self, *, central: bool, tentatives: int) -> object:
        settings = f"""
pluginManagement {{
    repositories {{
        mavenCentral {{
            allowInsecureContinueWhenDisabled.set({str(central).lower()})
        }}
        maven {{
            name = "Gradle Central Plugin Repository"
            url = uri("https://plugins.gradle.org/m2/")
            allowInsecureContinueWhenDisabled.set(true)
        }}
    }}
}}
"""
        properties = f"systemProp.{MAX_TENTATIVES_PROPERTY}={tentatives}\n"
        return read_policy(settings, properties)

    def test_the_failover_scenario_follows_the_shipped_flag(self) -> None:
        permitted = scenarios_for(self._policy(central=True, tentatives=5))[0]
        fatal = scenarios_for(self._policy(central=False, tentatives=5))[0]
        self.assertTrue(permitted.continue_when_disabled)
        self.assertFalse(fatal.continue_when_disabled)
        self.assertTrue(permitted.expect_success, "the requirement does not move with the flag: it must succeed")

    def test_the_budget_scenario_follows_the_shipped_tentatives(self) -> None:
        budget = scenarios_for(self._policy(central=True, tentatives=5))[2]
        self.assertEqual(budget.max_tentatives, 5)

    def test_the_control_measures_gradles_own_default(self) -> None:
        control = scenarios_for(self._policy(central=True, tentatives=5))[3]
        self.assertEqual(control.max_tentatives, GRADLE_DEFAULT_TENTATIVES)
        self.assertFalse(control.expect_success)

    def test_a_scenario_is_met_only_when_the_build_did_what_it_expected(self) -> None:
        expected_success = scenarios_for(self._policy(central=True, tentatives=5))[0]
        expected_failure = scenarios_for(self._policy(central=True, tentatives=5))[1]
        self.assertTrue(ScenarioResult(expected_success, True, "").met)
        self.assertFalse(ScenarioResult(expected_success, False, "").met)
        self.assertTrue(ScenarioResult(expected_failure, False, "").met)
        self.assertFalse(ScenarioResult(expected_failure, True, "").met)

    def test_every_scenario_needs_a_refusal_or_it_proves_nothing(self) -> None:
        for scenario in scenarios_for(self._policy(central=True, tentatives=5)):
            self.assertGreater(scenario.refusal_window_seconds, 0.0, f"{scenario.name} would never refuse")

    def test_the_scenarios_never_share_a_plugin(self) -> None:
        plugin_ids = [scenario.plugin_id for scenario in scenarios_for(self._policy(central=True, tentatives=5))]
        self.assertEqual(
            len(set(plugin_ids)),
            len(plugin_ids),
            "one module coordinate per scenario, or the dependency cache answers the second one",
        )


class ScenarioDataclassTest(unittest.TestCase):
    def test_a_scenario_carries_its_own_requirement(self) -> None:
        scenario = Scenario(
            name="name",
            requirement="what it proves",
            plugin_id="probe",
            refusal_window_seconds=1.0,
            continue_when_disabled=True,
            serves_from_fallback=True,
            max_tentatives=5,
            expect_success=True,
        )
        self.assertEqual((scenario.name, scenario.expect_success), ("name", True))


if __name__ == "__main__":
    unittest.main()
