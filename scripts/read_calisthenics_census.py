#!/usr/bin/env python3
"""The calisthenics census: the `else` leaves and the nesting depth, per unit.

**Why this exists.** `AGENTS.md` (code style) says "early returns over nested ifs" and "max 2 levels
of indentation"; the repository's own ruleset counts both: `NoElse`
(`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoElse.kt`) one finding per `else` keyword and
per `when` entry's `else ->`, and `NestedControlFlowDepth`
(`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NestedControlFlowDepth.kt`) one finding per
function whose nesting is deeper than `allowedDepth`, at the depth the message states. Both rules are
active and their debt sits in each compilation's `detekt-baseline-*.xml`, so a normal run is green
and cannot say whether an area is clean. Moving those baselines aside and counting the reports says
it.

**A measurement, not a gate.** Nothing in the build fails on its output. The census is the proof an
area is clean and the number a commit body quotes; the gate is the detekt tasks themselves.

**Run it with the baselines aside**, so the reports carry the findings the ratchet hides. Each
module keeps its own directory, because every module names its files the same way:

```sh
baselines=()
for baseline in */detekt-baseline-*.xml extensions/*/detekt-baseline-*.xml; do
  mkdir -p "build/baselines-aside/$(dirname "$baseline")"
  mv "$baseline" "build/baselines-aside/$baseline"
  baselines+=("$baseline")
done
devjob scripts/gradlew-jbr :app:detektDebug :app:detektDebugUnitTest \
  :app:detektDebugAndroidTest :extension-api:detektDebug :extension-api:detektDebugUnitTest \
  :extensions:git:detektDebug :extensions:git:detektDebugUnitTest \
  :extensions:ai:detektDebug :extensions:ai:detektDebugUnitTest \
  :detekt-rules:detektMain :detekt-rules:detektTest \
  :call-graph:detektMain :call-graph:detektTest --continue
python3 scripts/read_calisthenics_census.py
for baseline in "${baselines[@]}"; do
  mv "build/baselines-aside/$baseline" "$baseline"
done
```

The aggregate `detekt.xml` and `release.xml` reports are deliberately not read: they overlap the
per-compilation reports, and the per-compilation set is the one the gate runs.

Tests in read_calisthenics_census_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import re
import sys
import xml.etree.ElementTree as ElementTree
from collections.abc import Iterable, Sequence
from pathlib import Path
from typing import Protocol, TextIO

REPO = Path(__file__).resolve().parent.parent

#: The modules that load `:detekt-rules`, and the compilations the `detekt` hook names.
MODULES = ("app", "extension-api", "extensions/git", "extensions/ai", "detekt-rules", "call-graph")
COMPILATIONS = ("debug", "debugUnitTest", "debugAndroidTest", "main", "test")

#: The message `NoElse.kt` writes for a `when` entry, against its "`else` keyword" for an `if`.
WHEN_ENTRY = "`else ->` entry"

#: The message `NestedControlFlowDepth.kt` writes, whose number is the function's deepest nesting.
NESTING_DEPTH_MESSAGE = re.compile(r"nests control flow (\d+) levels deep")

#: The rule sources read, as detekt writes them.
NO_ELSE = "detekt.NoElse"
NESTING_DEPTH = "detekt.NestedControlFlowDepth"


@dataclasses.dataclass(frozen=True)
class Finding:
    """One `else` leaf, at the position detekt reported it."""

    file: str
    line: int
    column: int
    kind: str


@dataclasses.dataclass(frozen=True)
class DepthFinding:
    """One function nested past `allowedDepth`, at the position detekt reported it."""

    file: str
    line: int
    column: int
    depth: int


class Positioned(Protocol):
    """What both kinds of finding share: where the finding was reported.

    Read-only properties rather than attributes, so a frozen dataclass satisfies the protocol.
    """

    @property
    def file(self) -> str: ...

    @property
    def line(self) -> int: ...

    @property
    def column(self) -> int: ...


def _root(path: Path) -> ElementTree.Element:
    """The report's root, read as text so the parser matches the other readers in `scripts/`."""
    return ElementTree.fromstring(path.read_text(encoding="utf-8"))


def _errors(report: Path, source: str) -> list[tuple[str, ElementTree.Element]]:
    """Every error one rule wrote in a detekt XML report, with the file it names."""
    root = _root(report)
    return [
        (element.get("name", ""), error)
        for element in root.iter("file")
        for error in element.findall("error")
        if error.get("source") == source
    ]


def no_else_findings_in(report: Path) -> list[Finding]:
    """Every `NoElse` finding in one detekt XML report.

    ```
    no_else_findings_in(Path("app/build/reports/detekt/debug.xml"))
    # [Finding(file='app/src/main/.../A.kt', line=10, column=5, kind='if')]
    ```
    """
    return [
        Finding(name, int(error.get("line", "0")), int(error.get("column", "0")), _else_kind(error))
        for name, error in _errors(report, NO_ELSE)
    ]


def nesting_depth_findings_in(report: Path) -> list[DepthFinding]:
    """Every `NestedControlFlowDepth` finding in one detekt XML report, at its stated depth.

    ```
    nesting_depth_findings_in(Path("app/build/reports/detekt/debug.xml"))
    # [DepthFinding(file='app/src/main/.../A.kt', line=10, column=5, depth=3)]
    ```
    """
    return [
        DepthFinding(name, int(error.get("line", "0")), int(error.get("column", "0")), _depth(error))
        for name, error in _errors(report, NESTING_DEPTH)
    ]


def _else_kind(error: ElementTree.Element) -> str:
    return "when" if WHEN_ENTRY in error.get("message", "") else "if"


def _depth(error: ElementTree.Element) -> int:
    """The nesting depth the rule's message states.

    A finding whose message carries no depth is an error rather than a skipped row: dropping it
    would let this census print a zero for a report that is not clean.
    """
    message = error.get("message", "")
    match = NESTING_DEPTH_MESSAGE.search(message)
    if match is None:
        raise ValueError(
            f"nesting-depth message carried no depth: {message!r} (expected 'nests control flow <n> levels deep ...')"
        )
    return int(match.group(1))


def unique[Placed: Positioned](findings: Iterable[Placed]) -> list[Placed]:
    """The findings with repeats removed, so a report read twice counts once."""
    return sorted(set(findings), key=lambda finding: (finding.file, finding.line, finding.column))


def unit_of(file: str) -> tuple[str, str]:
    """The Gradle module and source set a report path belongs to.

    ```
    unit_of("extensions/ai/src/main/java/D.kt")
    # (':extensions:ai', 'main')
    ```
    """
    head, _, tail = file.partition("/src/")
    source_set, _, _ = tail.partition("/")
    return f":{head.replace('/', ':')}", source_set


def counts_by_unit(findings: Iterable[Positioned]) -> dict[tuple[str, str], int]:
    """The number of findings per (module, source set), in the order first seen."""
    counts: dict[tuple[str, str], int] = {}
    for finding in findings:
        unit = unit_of(finding.file)
        counts[unit] = counts.get(unit, 0) + 1
    return counts


def kind_counts(findings: Iterable[Finding]) -> dict[str, int]:
    """How many findings are an `if` keyword and how many a `when` entry."""
    counts = {"if": 0, "when": 0}
    for finding in findings:
        counts[finding.kind] += 1
    return counts


def depth_histogram(findings: Iterable[DepthFinding]) -> dict[int, int]:
    """How many functions sit at each depth, shallowest first.

    ```
    depth_histogram([DepthFinding("A.kt", 1, 1, 3), DepthFinding("B.kt", 2, 1, 3)])
    # {3: 2}
    ```
    """
    counts: dict[int, int] = {}
    for finding in findings:
        counts[finding.depth] = counts.get(finding.depth, 0) + 1
    return dict(sorted(counts.items()))


def baseline_ids(baselines: Iterable[Path], rule: str) -> list[str]:
    """The `<rule>:` ids the baselines still suppress, so the ratchet's own size is visible.

    The rule is matched as the id's prefix, never as a substring: a file named
    `NestedControlFlowDepthTest.kt` also appears inside `OneDotPerExpression:` ids.
    """
    prefix = f"{rule}:"
    ids: list[str] = []
    for baseline in baselines:
        root = _root(baseline)
        ids.extend(text for element in root.iter("ID") if (text := element.text or "").startswith(prefix))
    return ids


def default_reports(repo: Path) -> list[Path]:
    """The per-compilation reports the gate writes, skipping the ones a module does not have."""
    paths = [
        repo / module / "build/reports/detekt" / f"{compilation}.xml"
        for module in MODULES
        for compilation in COMPILATIONS
    ]
    return [path for path in paths if path.exists()]


def default_baselines(repo: Path) -> list[Path]:
    """Every module's `detekt-baseline-<compilation>.xml`, at the module root."""
    root_level = repo.glob("*/detekt-baseline-*.xml")
    extension_level = repo.glob("extensions/*/detekt-baseline-*.xml")
    return sorted([*root_level, *extension_level])


def _table(rows: Iterable[tuple[str, str, int]], head: tuple[str, str, str]) -> list[str]:
    """A three-column table: the unit, its source set and its count."""
    return [
        f"{head[0]:18} {head[1]:12} {head[2]:>8}",
        *(f"{unit:18} {source:12} {count:8}" for unit, source, count in rows),
    ]


def render_no_else(findings: Sequence[Finding], ids: Sequence[str]) -> str:
    """The `NoElse` census as plain text: a row per unit, the kinds, then the baselines' ids."""
    counts = counts_by_unit(findings)
    kinds = kind_counts(findings)
    rows = _table(((unit, source, count) for (unit, source), count in counts.items()), ("unit", "source", "leaves"))
    return "\n".join(
        [
            "NoElse",
            *rows,
            f"total: {len(findings)} leaves",
            f"if-else {kinds['if']}, when-else {kinds['when']}",
            f"baseline NoElse ids: {len(ids)}",
        ]
    )


def render_nesting_depth(findings: Sequence[DepthFinding], ids: Sequence[str]) -> str:
    """The depth census as plain text: a row per unit, the depth histogram, then the baselines' ids."""
    counts = counts_by_unit(findings)
    histogram = depth_histogram(findings)
    rows = _table(((unit, source, count) for (unit, source), count in counts.items()), ("unit", "source", "findings"))
    depths = [f"depth {depth}: {count}" for depth, count in histogram.items()]
    return "\n".join(
        [
            "NestedControlFlowDepth",
            *rows,
            f"total: {len(findings)} findings",
            *(["depth histogram:", *depths] if depths else ["depth histogram: empty"]),
            f"baseline NestedControlFlowDepth ids: {len(ids)}",
        ]
    )


def run(repo: Path, out: TextIO, errors: TextIO) -> int:
    """Print both censuses for [repo]'s reports and baselines, refusing to read none.

    A zero with nothing read is not a census: it is indistinguishable from an area that is clean,
    so the directory a clean build leaves behind is an error rather than a `0`.

    ```
    run(Path("."), sys.stdout, sys.stderr)
    # 0, and both censuses on stdout
    ```
    """
    reports = default_reports(repo)
    if not reports:
        errors.write(f"no detekt report under {repo}/<module>/build/reports/detekt; run the gate first\n")
        return 1
    no_else = unique(finding for report in reports for finding in no_else_findings_in(report))
    depth = unique(finding for report in reports for finding in nesting_depth_findings_in(report))
    baselines = default_baselines(repo)
    out.write(render_no_else(no_else, baseline_ids(baselines, "NoElse")) + "\n\n")
    out.write(render_nesting_depth(depth, baseline_ids(baselines, "NestedControlFlowDepth")) + "\n")
    out.write(f"reports read: {len(reports)}\n")
    return 0


def main() -> int:
    """Print both censuses for the reports and baselines on disk."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", type=Path, default=REPO, help="repository root (default: this checkout)")
    arguments = parser.parse_args()
    return run(arguments.repo, sys.stdout, sys.stderr)


if __name__ == "__main__":
    raise SystemExit(main())
