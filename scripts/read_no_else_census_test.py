#!/usr/bin/env python3
"""Tests for read_no_else_census.py."""

from __future__ import annotations

import re
import tempfile
import unittest
from io import StringIO
from pathlib import Path

from read_no_else_census import (
    MODULES,
    REPO,
    Finding,
    baseline_ids,
    counts_by_unit,
    default_reports,
    findings_in,
    kind_counts,
    render,
    run,
    unique,
)

REPORT = """<?xml version="1.0" encoding="UTF-8"?>
<checkstyle version="4.3">
  <file name="{file}">
{errors}
  </file>
</checkstyle>
"""

ERROR = (
    '    <error line="{line}" column="5" severity="warning" '
    'message="An {kind} is a second path a reader must hold." source="detekt.NoElse" />'
)

BASELINE = """<?xml version="1.0" ?>
<SmellBaseline>
  <ManuallySuppressedIssues></ManuallySuppressedIssues>
  <CurrentIssues>
{ids}
  </CurrentIssues>
</SmellBaseline>
"""


def _tree(files: dict[str, str]) -> Path:
    root = Path(tempfile.mkdtemp())
    for name, body in files.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")
    return root


def _report(root: Path, name: str, file: str, errors: list[tuple[int, str]]) -> Path:
    path = root / name
    body = REPORT.format(file=file, errors="\n".join(ERROR.format(line=line, kind=kind) for line, kind in errors))
    path.write_text(body, encoding="utf-8")
    return path


def _baseline(root: Path, name: str, ids: list[str]) -> Path:
    path = root / name
    path.write_text(BASELINE.format(ids="\n".join(f"    <ID>{i}</ID>" for i in ids)), encoding="utf-8")
    return path


class FindingsInTest(unittest.TestCase):
    def test_reads_the_if_keyword_and_the_when_entry(self) -> None:
        root = _tree({})
        report = _report(
            root,
            "debug.xml",
            "app/src/main/java/com/jupydroid/app/A.kt",
            [(10, "`else` keyword"), (20, "`else ->` entry")],
        )

        found = findings_in(report)

        self.assertEqual(
            found,
            [
                Finding("app/src/main/java/com/jupydroid/app/A.kt", 10, 5, "if"),
                Finding("app/src/main/java/com/jupydroid/app/A.kt", 20, 5, "when"),
            ],
        )

    def test_ignores_other_rules(self) -> None:
        root = _tree({})
        path = root / "debug.xml"
        path.write_text(
            REPORT.format(
                file="app/src/main/java/A.kt",
                errors=(
                    '    <error line="3" column="1" severity="warning" '
                    'message="brain method" source="detekt.LongMethod" />'
                ),
            ),
            encoding="utf-8",
        )

        self.assertEqual(findings_in(path), [])


class UniqueTest(unittest.TestCase):
    def test_one_finding_read_from_two_reports_is_counted_once(self) -> None:
        one = Finding("app/src/main/java/A.kt", 10, 5, "if")

        self.assertEqual(unique([one, one]), [one])


class CountsByUnitTest(unittest.TestCase):
    def test_splits_by_module_and_source_set(self) -> None:
        findings = [
            Finding("app/src/main/java/A.kt", 1, 1, "if"),
            Finding("app/src/main/java/B.kt", 2, 1, "when"),
            Finding("app/src/test/java/C.kt", 3, 1, "if"),
            Finding("extensions/ai/src/main/java/D.kt", 4, 1, "if"),
        ]

        self.assertEqual(
            counts_by_unit(findings),
            {
                (":app", "main"): 2,
                (":app", "test"): 1,
                (":extensions:ai", "main"): 1,
            },
        )

    def test_kinds_are_counted_apart(self) -> None:
        findings = [
            Finding("app/src/main/java/A.kt", 1, 1, "if"),
            Finding("app/src/main/java/A.kt", 2, 1, "if"),
            Finding("app/src/main/java/A.kt", 3, 1, "when"),
        ]

        self.assertEqual(kind_counts(findings), {"if": 2, "when": 1})


class BaselineIdsTest(unittest.TestCase):
    def test_counts_only_no_else_ids(self) -> None:
        root = _tree({})
        path = _baseline(
            root,
            "detekt-baseline-debug.xml",
            ["NoElse:A.kt:else", "LongMethod:A.kt:run", "NoElse:B.kt:else -&gt; 0"],
        )

        self.assertEqual(baseline_ids([path]), ["NoElse:A.kt:else", "NoElse:B.kt:else -> 0"])


class HookParityTest(unittest.TestCase):
    """The module list is the commit gate's own, so a module the hook adds cannot go silently unread."""

    def test_names_every_module_the_detekt_hook_analyses(self) -> None:
        hook = (REPO / ".pre-commit-config.yaml").read_text(encoding="utf-8")
        named = set(re.findall(r":([a-z][a-z-]+(?::[a-z][a-z-]+)?):detekt(?:Main|Test|Debug[A-Za-z]*)", hook))

        self.assertEqual({module.replace(":", "/") for module in named}, set(MODULES))


class DefaultReportsTest(unittest.TestCase):
    def test_reads_every_report_the_gate_writes(self) -> None:
        names = [
            f"{module}/build/reports/detekt/{compilation}.xml"
            for module in MODULES
            for compilation in ("debug", "debugUnitTest", "debugAndroidTest", "main", "test")
        ]
        root = _tree({name: REPORT.format(file="A.kt", errors="") for name in names})

        reports = default_reports(root)

        self.assertEqual({report.relative_to(root).as_posix() for report in reports}, set(names))


class RunTest(unittest.TestCase):
    def test_refuses_a_census_with_no_report_to_read(self) -> None:
        root = _tree({})
        out, errors = StringIO(), StringIO()

        status = run(root, out, errors)

        self.assertEqual(status, 1)
        self.assertEqual(out.getvalue(), "")
        self.assertIn("no detekt report", errors.getvalue())

    def test_prints_the_census_and_how_many_reports_it_read(self) -> None:
        root = _tree({"app/build/reports/detekt/debug.xml": REPORT.format(file="A.kt", errors="")})
        out, errors = StringIO(), StringIO()

        status = run(root, out, errors)

        self.assertEqual(status, 0)
        self.assertEqual(errors.getvalue(), "")
        self.assertIn("total: 0 leaves", out.getvalue())
        self.assertIn("reports read: 1", out.getvalue())


class RenderTest(unittest.TestCase):
    def test_an_empty_census_prints_zero_everywhere(self) -> None:
        text = render([], [])

        self.assertIn("total", text)
        self.assertIn(" 0 ", text)
        self.assertIn("baseline NoElse ids: 0", text)

    def test_prints_the_unit_and_the_kinds(self) -> None:
        text = render([Finding("app/src/main/java/A.kt", 1, 1, "when")], ["NoElse:A.kt:else"])

        self.assertIn(":app", text)
        self.assertIn("main", text)
        self.assertIn("when-else 1", text)
        self.assertIn("baseline NoElse ids: 1", text)


if __name__ == "__main__":
    unittest.main()
