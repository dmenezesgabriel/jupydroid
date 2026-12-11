#!/usr/bin/env python3
"""Replays a Gradle repository that refuses requests, against the settings this repository ships.

Gradle retries a transient repository failure `org.gradle.internal.repository.max.tentatives` times
(default 3, an initial backoff of 1 s, doubling) and then disables that repository for the rest of the
build; since 9.3 a disabled repository ends the build unless the repository sets
`allowInsecureContinueWhenDisabled`. A shared CI runner's address is therefore one throttling
response away from `Plugin [id: …] was not found in any of the following sources`.

This script points a throw-away build at repositories that answer 429 (see
`refusing_gradle_repository.py`) and measures what the shipped `settings.gradle.kts` and
`gradle.properties` do about it. It exits non-zero when the shipped configuration still ends the
build, so it fails before a fix.

    uv run --locked python scripts/check_gradle_repository_failover.py

The scenario whose requirement is "the shipped retry budget outlasts a refusal" is what proves the
`systemProp.` lines in `gradle.properties` reach the Gradle daemon at all: with the default budget the
same window fails the build, so a `systemProp.` line that never reaches the daemon cannot pass for one
that does.
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import subprocess
import tempfile
from collections.abc import Iterable
from contextlib import ExitStack
from dataclasses import dataclass
from pathlib import Path

from refusing_gradle_repository import (
    WINDOW_THAT_NEVER_ENDS,
    ServingRepository,
    plugin_files,
    write_fixture,
)

ROOT = Path(__file__).resolve().parent.parent
SETTINGS_FILE = ROOT / "settings.gradle.kts"
PROPERTIES_FILE = ROOT / "gradle.properties"
GRADLEW = ROOT / "scripts" / "gradlew-jbr"

MAX_TENTATIVES_PROPERTY = "org.gradle.internal.repository.max.tentatives"
INITIAL_BACKOFF_PROPERTY = "org.gradle.internal.repository.initial.backoff"

# Gradle's own defaults. The two control scenarios measure them rather than trust a document: if Gradle
# ever changes them, the controls start failing the same gate the requirement does.
GRADLE_DEFAULT_TENTATIVES = 3
GRADLE_DEFAULT_INITIAL_BACKOFF_MS = 1000

# A replay budget short enough for a CI step. The scenario measures the tentative *count*; the shipped
# spacing is asserted against gradle.properties by the unit tests, and a wall-clock replay at 5 s per
# tentative would wait 75 s to prove the same thing.
REPLAY_INITIAL_BACKOFF_MS = 200
# Long enough that three tentatives all land inside it and five all escape it: at 200 ms the default
# attempts sit at 0 s / 0.2 s / 0.6 s and the shipped ones at 0 s / 0.2 s / 0.6 s / 1.4 s / 3.0 s.
REFUSAL_WINDOW_SECONDS = 2.0

GRADLE_TIMEOUT_SECONDS = 300
REPOSITORY_NAMES = ("google", "mavenCentral", "gradlePluginPortal")

# `gradlePluginPortal()` is typed `ArtifactRepository`, so a setting that only `MavenArtifactRepository`
# carries has to declare the portal as a Maven repository; its name and URL are Gradle's own.
PLUGIN_PORTAL_URL = "plugins.gradle.org/m2"
PLUGIN_PORTAL_NAME = "Gradle Central Plugin Repository"

_TRUE_FLAG = re.compile(r"allowInsecureContinueWhenDisabled\s*\.\s*set\(\s*true\s*\)")


@dataclass(frozen=True)
class RepositoryPolicy:
    """What the shipped build files tell Gradle to do when a repository refuses.

    `continue_when_disabled` is true for a repository only when *every* declaration of it in
    `settings.gradle.kts` carries the flag: one block left fatal keeps the failure reachable.
    """

    continue_when_disabled: dict[str, bool]
    max_tentatives: int
    initial_backoff_ms: int


@dataclass(frozen=True)
class Scenario:
    """One Gradle invocation and what it has to show."""

    name: str
    requirement: str
    plugin_id: str
    refusal_window_seconds: float
    continue_when_disabled: bool
    serves_from_fallback: bool
    max_tentatives: int
    expect_success: bool


@dataclass(frozen=True)
class ScenarioResult:
    scenario: Scenario
    succeeded: bool
    detail: str
    tail: str = ""

    @property
    def met(self) -> bool:
        return self.succeeded == self.scenario.expect_success


def repositories_blocks(settings_text: str) -> list[str]:
    """Every `repositories { … }` body in a settings script, with its braces removed."""
    matches = re.finditer(r"^ *repositories *\{", settings_text, re.MULTILINE)
    return [_braced_body(settings_text, match.start()) for match in matches]


def _braced_body(text: str, start: int) -> str:
    opening = text.index("{", start)
    depth = 0
    for index in range(opening, len(text)):
        character = text[index]
        if character == "{":
            depth += 1
        elif character == "}":
            depth -= 1
            if depth == 0:
                return text[opening + 1 : index]
    raise ValueError(f"unbalanced braces from offset {start}: expected a matching '}}' in this settings script")


def _declarations(block: str) -> list[tuple[int, str]]:
    """Where each known repository is declared, ignoring the same word inside a group filter."""
    found: list[tuple[int, str]] = []
    for name in REPOSITORY_NAMES:
        found.extend((match.start(), name) for match in re.finditer(rf"^ *{name} *[{{(]", block, re.MULTILINE))
    found.extend((match.start(), "explicit") for match in re.finditer(r"^ *maven *[({]", block, re.MULTILINE))
    return sorted(found)


def _repository_name(label: str, segment: str) -> str | None:
    """The repository a declaration configures: an accessor's name, or the portal's own declaration."""
    if label != "explicit":
        return label
    if PLUGIN_PORTAL_URL in segment or PLUGIN_PORTAL_NAME in segment:
        return "gradlePluginPortal"
    return None


def repository_flags(settings_text: str) -> dict[str, bool]:
    """For each known repository, whether every declaration of it may be skipped once disabled."""
    occurrences: dict[str, list[bool]] = {name: [] for name in REPOSITORY_NAMES}
    for block in repositories_blocks(settings_text):
        declarations = _declarations(block)
        for position, (offset, label) in enumerate(declarations):
            end = declarations[position + 1][0] if position + 1 < len(declarations) else len(block)
            segment = block[offset:end]
            name = _repository_name(label, segment)
            if name is None:
                continue
            occurrences[name].append(_TRUE_FLAG.search(segment) is not None)
    return {name: bool(values) and all(values) for name, values in occurrences.items()}


def gradle_property(properties_text: str, name: str, default: int) -> int:
    """A `systemProp.` line's integer value, or Gradle's own default when the line is absent."""
    match = re.search(rf"^ *systemProp\.{re.escape(name)} *= *(\d+) *$", properties_text, re.MULTILINE)
    return int(match.group(1)) if match else default


def read_policy(settings_text: str, properties_text: str) -> RepositoryPolicy:
    return RepositoryPolicy(
        continue_when_disabled=repository_flags(settings_text),
        max_tentatives=gradle_property(properties_text, MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES),
        initial_backoff_ms=gradle_property(
            properties_text, INITIAL_BACKOFF_PROPERTY, GRADLE_DEFAULT_INITIAL_BACKOFF_MS
        ),
    )


def scenarios_for(policy: RepositoryPolicy) -> list[Scenario]:
    """The shipped behaviour, and the controls that show the behaviour is what decides each one."""
    return [
        _failover_scenario(policy),
        _fatal_control(policy),
        _budget_scenario(policy),
        _default_budget_control(),
    ]


def _failover_scenario(policy: RepositoryPolicy) -> Scenario:
    return Scenario(
        name="shipped-fails-over-to-the-peer",
        requirement="a repository that refuses for its whole budget is skipped, and the peer serves the plugin",
        plugin_id="probe-failover",
        refusal_window_seconds=WINDOW_THAT_NEVER_ENDS,
        continue_when_disabled=policy.continue_when_disabled["mavenCentral"],
        serves_from_fallback=True,
        max_tentatives=policy.max_tentatives,
        expect_success=True,
    )


def _fatal_control(policy: RepositoryPolicy) -> Scenario:
    return Scenario(
        name="control-a-fatal-repository-ends-the-build",
        requirement="without the flag the same peer is never asked, so the plugin is not found",
        plugin_id="probe-fatal",
        refusal_window_seconds=WINDOW_THAT_NEVER_ENDS,
        continue_when_disabled=False,
        serves_from_fallback=True,
        max_tentatives=policy.max_tentatives,
        expect_success=False,
    )


def _budget_scenario(policy: RepositoryPolicy) -> Scenario:
    return Scenario(
        name="shipped-budget-outlasts-the-window",
        requirement="the shipped tentative count survives a refusal window that outlasts Gradle's default",
        plugin_id="probe-budget",
        refusal_window_seconds=REFUSAL_WINDOW_SECONDS,
        continue_when_disabled=False,
        serves_from_fallback=False,
        max_tentatives=policy.max_tentatives,
        expect_success=True,
    )


def _default_budget_control() -> Scenario:
    return Scenario(
        name="control-gradles-default-budget-is-not-enough",
        requirement="three tentatives die inside the same window, which is the failure this item is about",
        plugin_id="probe-default-budget",
        refusal_window_seconds=REFUSAL_WINDOW_SECONDS,
        continue_when_disabled=False,
        serves_from_fallback=False,
        max_tentatives=GRADLE_DEFAULT_TENTATIVES,
        expect_success=False,
    )


class FixtureBuild:
    """A throw-away build pointed at a refusing repository, cleaned up when the scenario ends."""

    def __init__(self, scenario: Scenario) -> None:
        self._scenario = scenario
        self._stack = ExitStack()
        self._directory = Path(tempfile.mkdtemp(prefix="gradle-failover-probe-"))

    def __enter__(self) -> Path:
        primary = self._stack.enter_context(
            ServingRepository(plugin_files("primary", self._scenario.plugin_id), self._scenario.refusal_window_seconds)
        )
        fallback = None
        if self._scenario.serves_from_fallback:
            fallback = self._stack.enter_context(
                ServingRepository(plugin_files("fallback", self._scenario.plugin_id), 0.0)
            )
        write_fixture(
            self._directory,
            plugin_id=self._scenario.plugin_id,
            primary_port=primary.port,
            fallback_port=fallback.port if fallback is not None else None,
            continue_when_disabled=self._scenario.continue_when_disabled,
            max_tentatives=self._scenario.max_tentatives,
            initial_backoff_ms=REPLAY_INITIAL_BACKOFF_MS,
        )
        return self._directory

    def __exit__(self, *_: object) -> None:
        self._stack.close()
        shutil.rmtree(self._directory, ignore_errors=True)


def run_scenario(scenario: Scenario, verbose: bool = False) -> ScenarioResult:
    with FixtureBuild(scenario) as directory:
        completed = _run_gradle(directory, verbose)
    output = completed.stdout + completed.stderr
    return ScenarioResult(scenario, completed.returncode == 0, _detail_line(output), _tail(output))


def _gradle_arguments(project_directory: Path, verbose: bool) -> list[str]:
    arguments = [
        str(GRADLEW),
        "--project-dir",
        str(project_directory),
        "help",
        "--console=plain",
        "--no-configuration-cache",
        "--no-build-cache",
        "--stacktrace",
    ]
    if verbose:
        arguments.append("--info")
    return arguments


def _run_gradle(project_directory: Path, verbose: bool = False) -> subprocess.CompletedProcess[str]:
    return subprocess.run(  # noqa: S603 - a literal argv built here, no shell and no input
        _gradle_arguments(project_directory, verbose),
        cwd=ROOT,
        capture_output=True,
        text=True,
        timeout=GRADLE_TIMEOUT_SECONDS,
        check=False,
    )


_DETAIL = re.compile(
    r"was not found|Could not resolve|Could not GET|status code \d+|Unresolved reference|BUILD (SUCCESSFUL|FAILED)"
)
_TAIL_LINES = 30


def _detail_line(output: str) -> str:
    lines = [line.strip() for line in output.splitlines() if line.strip()]
    for line in lines:
        if _DETAIL.search(line):
            return line[:200]
    return lines[-1][:200] if lines else "no output"


def _tail(output: str) -> str:
    lines = [line.rstrip() for line in output.splitlines() if line.strip()]
    return "\n".join(lines[-_TAIL_LINES:])


def _report(policy: RepositoryPolicy, results: list[ScenarioResult]) -> dict[str, object]:
    return {
        "shipped": {
            "continue_when_disabled": policy.continue_when_disabled,
            "max_tentatives": policy.max_tentatives,
            "initial_backoff_ms": policy.initial_backoff_ms,
        },
        "scenarios": [
            {
                "name": result.scenario.name,
                "requirement": result.scenario.requirement,
                "expected_success": result.scenario.expect_success,
                "observed_success": result.succeeded,
                "met": result.met,
                "detail": result.detail,
            }
            for result in results
        ],
    }


def _print_report(policy: RepositoryPolicy, results: list[ScenarioResult]) -> None:
    flags = ", ".join(f"{name}={value}" for name, value in sorted(policy.continue_when_disabled.items()))
    print(f"shipped: {flags}; max.tentatives={policy.max_tentatives}; initial.backoff={policy.initial_backoff_ms} ms")
    for result in results:
        _print_scenario(result)


def _print_scenario(result: ScenarioResult) -> None:
    expected = "succeeds" if result.scenario.expect_success else "fails"
    observed = "success" if result.succeeded else "failure"
    verdict = "met" if result.met else "UNMET"
    print(f"  {result.scenario.name}: build {expected}, observed {observed} [{verdict}]")
    print(f"    {result.scenario.requirement}")
    print(f"    {result.detail}")
    if result.met:
        return
    for line in result.tail.splitlines():
        print(f"    | {line}")


def main(argv: Iterable[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="print the verdict as JSON")
    parser.add_argument("--verbose", action="store_true", help="ask Gradle for --info output")
    arguments = parser.parse_args(list(argv) if argv is not None else None)
    policy = read_policy(SETTINGS_FILE.read_text(encoding="utf-8"), PROPERTIES_FILE.read_text(encoding="utf-8"))
    results = [run_scenario(scenario, arguments.verbose) for scenario in scenarios_for(policy)]
    if arguments.json:
        print(json.dumps(_report(policy, results), indent=2))
    else:
        _print_report(policy, results)
    return 0 if all(result.met for result in results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
