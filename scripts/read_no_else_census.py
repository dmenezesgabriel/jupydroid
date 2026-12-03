#!/usr/bin/env python3
"""The `NoElse` census: how many `else` leaves stand, per module and source set.

**Why this exists.** `AGENTS.md` (code style) says "early returns over nested ifs" and "max 2 levels
of indentation"; `NoElse` (`detekt-rules/src/main/kotlin/com/jupydroid/detekt/NoElse.kt`) counts one
finding per `else` keyword and per `when` entry's `else ->`. The rule is active and the debt sits in
each compilation's `detekt-baseline-*.xml`, so a normal run is green and cannot say whether an area
is clean. Moving those baselines aside and counting the report says it.

**A measurement, not a gate.** Nothing in the build fails on its output. The census is the proof an
area is clean and the number a commit body quotes; the gate is the detekt tasks themselves.

**Run it with the baselines aside**, so the reports carry the findings the ratchet hides. Each
module keeps its own directory, because every module names its files the same way:

```sh
baselines=()
for baseline in */detekt-baseline-*.xml extensions/*/detekt-baseline-*.xml; do
  mkdir -p "/tmp/opencode/baselines/$(dirname "$baseline")"
  mv "$baseline" "/tmp/opencode/baselines/$baseline"
  baselines+=("$baseline")
done
devjob scripts/gradlew-jbr :app:detektDebug :app:detektDebugUnitTest \
  :app:detektDebugAndroidTest :extension-api:detektDebug :extension-api:detektDebugUnitTest \
  :extensions:git:detektDebug :extensions:git:detektDebugUnitTest \
  :extensions:ai:detektDebug :extensions:ai:detektDebugUnitTest \
  :detekt-rules:detektMain :detekt-rules:detektTest \
  :call-graph:detektMain :call-graph:detektTest --continue
python3 scripts/read_no_else_census.py
for baseline in "${baselines[@]}"; do
  mv "/tmp/opencode/baselines/$baseline" "$baseline"
done
```

The aggregate `detekt.xml` and `release.xml` reports are deliberately not read: they overlap the
per-compilation reports, and the per-compilation set is the one the gate runs.

Tests in read_no_else_census_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import sys
import xml.etree.ElementTree as ElementTree
from collections.abc import Iterable, Sequence
from pathlib import Path
from typing import TextIO

REPO = Path(__file__).resolve().parent.parent

#: The modules that load `:detekt-rules`, and the compilations the `detekt` hook names.
MODULES = ("app", "extension-api", "extensions/git", "extensions/ai", "detekt-rules", "call-graph")
COMPILATIONS = ("debug", "debugUnitTest", "debugAndroidTest", "main", "test")

#: The message `NoElse.kt` writes for a `when` entry, against its "`else` keyword" for an `if`.
WHEN_ENTRY = "`else ->` entry"


@dataclasses.dataclass(frozen=True)
class Finding:
    """One `else` leaf, at the position detekt reported it."""

    file: str
    line: int
    column: int
    kind: str


def _root(path: Path) -> ElementTree.Element:
    """The report's root, read as text so the parser matches the other readers in `scripts/`."""
    return ElementTree.fromstring(path.read_text(encoding="utf-8"))


def findings_in(report: Path) -> list[Finding]:
    """Every `NoElse` finding in one detekt XML report.

    ```
    findings_in(Path("app/build/reports/detekt/debug.xml"))
    # [Finding(file='app/src/main/.../A.kt', line=10, column=5, kind='if')]
    ```
    """
    root = _root(report)
    found: list[Finding] = []
    for element in root.iter("file"):
        found.extend(_findings_in_file(element))
    return found


def _findings_in_file(element: ElementTree.Element) -> list[Finding]:
    name = element.get("name", "")
    return [
        Finding(name, int(error.get("line", "0")), int(error.get("column", "0")), _kind(error))
        for error in element.findall("error")
        if error.get("source") == "detekt.NoElse"
    ]


def _kind(error: ElementTree.Element) -> str:
    return "when" if WHEN_ENTRY in error.get("message", "") else "if"


def unique(findings: Iterable[Finding]) -> list[Finding]:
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


def counts_by_unit(findings: Iterable[Finding]) -> dict[tuple[str, str], int]:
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


def baseline_ids(baselines: Iterable[Path]) -> list[str]:
    """The `NoElse:` ids the baselines still suppress, so the ratchet's own size is visible."""
    ids: list[str] = []
    for baseline in baselines:
        root = _root(baseline)
        ids.extend(element.text or "" for element in root.iter("ID") if (element.text or "").startswith("NoElse:"))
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


def render(findings: Sequence[Finding], ids: Sequence[str]) -> str:
    """The census as plain text: a row per module and source set, then the totals."""
    counts = counts_by_unit(findings)
    kinds = kind_counts(findings)
    rows = [f"{module:18} {source:12} {count:8}" for (module, source), count in counts.items()]
    return "\n".join(
        [
            f"{'unit':18} {'source':12} {'leaves':>8}",
            *rows,
            f"total: {len(findings)} leaves",
            f"if-else {kinds['if']}, when-else {kinds['when']}",
            f"baseline NoElse ids: {len(ids)}",
        ]
    )


def run(repo: Path, out: TextIO, errors: TextIO) -> int:
    """Print the census for [repo]'s reports and baselines, refusing to read none.

    A zero with nothing read is not a census: it is indistinguishable from an area that is clean,
    so the directory a clean build leaves behind is an error rather than a `0`.

    ```
    run(Path("."), sys.stdout, sys.stderr)
    # 0, and the census on stdout
    ```
    """
    reports = default_reports(repo)
    if not reports:
        errors.write(f"no detekt report under {repo}/<module>/build/reports/detekt; run the gate first\n")
        return 1
    findings = unique(finding for report in reports for finding in findings_in(report))
    out.write(render(findings, baseline_ids(default_baselines(repo))) + "\n")
    out.write(f"reports read: {len(reports)}\n")
    return 0


def main() -> int:
    """Print the census for the reports and baselines on disk."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", type=Path, default=REPO, help="repository root (default: this checkout)")
    arguments = parser.parse_args()
    return run(arguments.repo, sys.stdout, sys.stderr)


if __name__ == "__main__":
    raise SystemExit(main())
