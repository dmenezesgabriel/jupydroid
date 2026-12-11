#!/usr/bin/env python3
"""Replays a Gradle repository that refuses requests, against the retry budget this repository ships.

Gradle retries a repository that answers `429`, `408` or a 5xx
`org.gradle.internal.repository.max.tentatives` times (default 3), waiting
`org.gradle.internal.repository.initial.backoff` ms (default 1 s) and doubling, then disables that
repository for the rest of the build. The default budget's last attempt leaves 3 s in, which a
throttled registry outlasts: a GitHub runner's cold build-script classpath is answered
`429 Too Many Requests` by Maven Central, and the build dies 10-27 s into configuration with
`Could not GET … 429` or `Plugin [id: …] was not found` (`gradle.properties` carries the wider budget).

This script points a throw-away build at a repository that answers `429` (see
`refusing_gradle_repository.py`) and measures both shapes those failures took: a plugin marker and a
build-script classpath dependency. Every scenario prints how often the repository was asked, which is
what separates `Gradle retried the budget` from `Gradle stopped after one` — the build's own message
says only "not found" or "Could not resolve".

    uv run --locked python scripts/check_gradle_repository_retry.py

The controls are what make the two required scenarios mean something: the same refusal kills the same
build at Gradle's default tentatives, so a budget that never reaches the daemon cannot pass for one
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
from uuid import uuid4

from refusing_gradle_repository import (
    ResolutionShape,
    ServingRepository,
    classpath_files,
    plugin_files,
    write_fixture,
)

ROOT = Path(__file__).resolve().parent.parent
PROPERTIES_FILE = ROOT / "gradle.properties"
GRADLEW = ROOT / "scripts" / "gradlew-jbr"

MAX_TENTATIVES_PROPERTY = "org.gradle.internal.repository.max.tentatives"
INITIAL_BACKOFF_PROPERTY = "org.gradle.internal.repository.initial.backoff"

# Gradle's own defaults. The control scenarios measure them rather than trust a document: if Gradle
# ever changes them, the controls start failing the same gate the requirement does.
GRADLE_DEFAULT_TENTATIVES = 3
GRADLE_DEFAULT_INITIAL_BACKOFF_MS = 1000

# A replay budget short enough for a CI step. The scenario measures the tentative *count*; the shipped
# spacing is asserted against gradle.properties by the unit tests, and a wall-clock replay at 5 s per
# tentative would wait 75 s to prove the same thing.
REPLAY_INITIAL_BACKOFF_MS = 200
# Long enough that three tentatives all land inside it and the shipped seven escape it: at 200 ms the
# default attempts sit at 0 s / 0.2 s / 0.6 s and the shipped ones at 0 s / 0.2 s / 0.6 s / 1.4 s / 3.0 s.
REFUSAL_WINDOW_SECONDS = 2.0

GRADLE_TIMEOUT_SECONDS = 300


@dataclass(frozen=True)
class RepositoryPolicy:
    """What the shipped build files tell Gradle to do about a repository that refuses."""

    max_tentatives: int
    initial_backoff_ms: int


@dataclass(frozen=True)
class Shape:
    """The name, probe coordinate and claim one resolution shape carries in the report."""

    suffix: str
    probe_name: str
    requirement: str


_SHAPES: dict[ResolutionShape, Shape] = {
    ResolutionShape.PLUGIN_MARKER: Shape(
        suffix="plugin-marker",
        probe_name="probe-plugin-marker",
        requirement="a plugin marker refused past Gradle's default budget still resolves",
    ),
    ResolutionShape.BUILD_SCRIPT_CLASSPATH: Shape(
        suffix="classpath",
        probe_name="probe-classpath",
        requirement="a build-script dependency refused past Gradle's default budget still resolves",
    ),
}


@dataclass(frozen=True)
class Scenario:
    """One Gradle invocation and what it has to show."""

    name: str
    requirement: str
    probe_name: str
    shape: ResolutionShape
    refusal_window_seconds: float
    max_tentatives: int
    expect_success: bool


@dataclass(frozen=True)
class ScenarioResult:
    scenario: Scenario
    succeeded: bool
    detail: str
    tail: str = ""
    attempts: int = 0
    arrival_offsets: tuple[float, ...] = ()

    @property
    def met(self) -> bool:
        """Whether the build did what the scenario expects — and a success was earned by the retries.

        A green build that asked the repository no more often than Gradle's default witnesses nothing:
        the dependency cache can answer every request, and then the budget was never exercised.
        """
        if self.succeeded != self.scenario.expect_success:
            return False
        if not self.scenario.expect_success:
            return True
        return self.attempts > GRADLE_DEFAULT_TENTATIVES

    @property
    def spread_seconds(self) -> float:
        """How long the attempts spanned: the default budget's last one leaves 3 s in."""
        return self.arrival_offsets[-1] if self.arrival_offsets else 0.0


def gradle_property(properties_text: str, name: str, default: int) -> int:
    """A `systemProp.` line's integer value, or Gradle's own default when the line is absent."""
    match = re.search(rf"^ *systemProp\.{re.escape(name)} *= *(\d+) *$", properties_text, re.MULTILINE)
    return int(match.group(1)) if match else default


def read_policy(properties_text: str) -> RepositoryPolicy:
    return RepositoryPolicy(
        max_tentatives=gradle_property(properties_text, MAX_TENTATIVES_PROPERTY, GRADLE_DEFAULT_TENTATIVES),
        initial_backoff_ms=gradle_property(
            properties_text, INITIAL_BACKOFF_PROPERTY, GRADLE_DEFAULT_INITIAL_BACKOFF_MS
        ),
    )


def scenarios_for(policy: RepositoryPolicy, run_token: str | None = None) -> list[Scenario]:
    """Both shapes CI failed in, each with the control that the retry budget is what decides it.

    `run_token` keeps each run's probe coordinate unseen by the dependency cache, so a scenario can
    never pass on an artifact an earlier run left behind.
    """
    token = run_token or uuid4().hex[:8]
    return [_scenario(shape, policy.max_tentatives, token, expect_success=True) for shape in ResolutionShape] + [
        _scenario(shape, GRADLE_DEFAULT_TENTATIVES, token, expect_success=False) for shape in ResolutionShape
    ]


def _scenario(shape: ResolutionShape, max_tentatives: int, token: str, *, expect_success: bool) -> Scenario:
    described = _SHAPES[shape]
    verdict = "outlasts" if expect_success else "dies-inside"
    requirement = described.requirement if expect_success else _CONTROL_REQUIREMENT
    return Scenario(
        name=f"{described.suffix}-{verdict}-the-window",
        requirement=requirement,
        probe_name=f"{described.probe_name}-{token}-{max_tentatives}",
        shape=shape,
        refusal_window_seconds=REFUSAL_WINDOW_SECONDS,
        max_tentatives=max_tentatives,
        expect_success=expect_success,
    )


_CONTROL_REQUIREMENT = "three tentatives die inside the same window, which is the failure this item is about"


class FixtureBuild:
    """A throw-away build pointed at a refusing repository, cleaned up when the scenario ends."""

    def __init__(self, scenario: Scenario) -> None:
        self._scenario = scenario
        self._stack = ExitStack()
        self._directory = Path(tempfile.mkdtemp(prefix="gradle-retry-probe-"))
        self._repository: ServingRepository | None = None

    def __enter__(self) -> Path:
        files_for = classpath_files if self._scenario.shape is ResolutionShape.BUILD_SCRIPT_CLASSPATH else plugin_files
        repository = self._stack.enter_context(
            ServingRepository(files_for(self._scenario.probe_name), self._scenario.refusal_window_seconds)
        )
        self._repository = repository
        write_fixture(
            self._directory,
            probe_name=self._scenario.probe_name,
            port=repository.port,
            max_tentatives=self._scenario.max_tentatives,
            initial_backoff_ms=REPLAY_INITIAL_BACKOFF_MS,
            shape=self._scenario.shape,
        )
        return self._directory

    @property
    def attempts(self) -> int:
        """How many requests the refusing repository saw: the count a retry budget is measured by."""
        return len(self._repository.arrivals) if self._repository is not None else 0

    @property
    def arrival_offsets(self) -> tuple[float, ...]:
        """Each request's arrival, in seconds from the first: the retry spacing, observed."""
        if self._repository is None or not self._repository.arrivals:
            return ()
        first = self._repository.arrivals[0]
        return tuple(round(arrival - first, 2) for arrival in self._repository.arrivals)

    def __exit__(self, *_: object) -> None:
        self._stack.close()
        shutil.rmtree(self._directory, ignore_errors=True)


def run_scenario(scenario: Scenario, verbose: bool = False) -> ScenarioResult:
    fixture = FixtureBuild(scenario)
    with fixture as directory:
        completed = _run_gradle(directory, verbose)
        attempts = fixture.attempts
        arrival_offsets = fixture.arrival_offsets
    output = completed.stdout + completed.stderr
    return ScenarioResult(
        scenario,
        completed.returncode == 0,
        _detail_line(output),
        _tail(output),
        attempts,
        arrival_offsets,
    )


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


def build_report(policy: RepositoryPolicy, results: list[ScenarioResult]) -> dict[str, object]:
    return {
        "shipped": {
            "max_tentatives": policy.max_tentatives,
            "initial_backoff_ms": policy.initial_backoff_ms,
        },
        "scenarios": [
            {
                "name": result.scenario.name,
                "requirement": result.scenario.requirement,
                "expected_success": result.scenario.expect_success,
                "observed_success": result.succeeded,
                "attempts": result.attempts,
                "arrival_offsets": list(result.arrival_offsets),
                "met": result.met,
                "detail": result.detail,
            }
            for result in results
        ],
    }


def _print_report(policy: RepositoryPolicy, results: list[ScenarioResult]) -> None:
    print(f"shipped: max.tentatives={policy.max_tentatives}; initial.backoff={policy.initial_backoff_ms} ms")
    for result in results:
        _print_scenario(result)


def _print_scenario(result: ScenarioResult) -> None:
    expected = "succeeds" if result.scenario.expect_success else "fails"
    observed = "success" if result.succeeded else "failure"
    verdict = "met" if result.met else "UNMET"
    print(f"  {result.scenario.name}: build {expected}, observed {observed} [{verdict}]")
    print(f"    {result.scenario.requirement}")
    print(f"    the refusing repository was asked {result.attempts} time(s) at {_spacing(result)}")
    print(f"    {result.detail}")
    if result.met:
        return
    for line in result.tail.splitlines():
        print(f"    | {line}")


def _spacing(result: ScenarioResult) -> str:
    """The arrivals as one line, so a report shows whether a budget retried or gave up."""
    offsets = ", ".join(f"{offset:.2f}s" for offset in result.arrival_offsets)
    return f"{result.spread_seconds:.2f}s in ({offsets})"


def main(argv: Iterable[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--json", action="store_true", help="print the verdict as JSON")
    parser.add_argument("--verbose", action="store_true", help="ask Gradle for --info output")
    arguments = parser.parse_args(list(argv) if argv is not None else None)
    policy = read_policy(PROPERTIES_FILE.read_text(encoding="utf-8"))
    results = [run_scenario(scenario, arguments.verbose) for scenario in scenarios_for(policy)]
    if arguments.json:
        print(json.dumps(build_report(policy, results), indent=2))
    else:
        _print_report(policy, results)
    return 0 if all(result.met for result in results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
