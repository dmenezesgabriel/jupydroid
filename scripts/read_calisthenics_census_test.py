#!/usr/bin/env python3
"""Tests for read_calisthenics_census.py."""

from __future__ import annotations

import re
import tempfile
import unittest
from io import StringIO
from pathlib import Path

from read_calisthenics_census import (
    MODULES,
    REPO,
    DepthFinding,
    Finding,
    baseline_ids,
    counts_by_unit,
    default_reports,
    depth_histogram,
    nesting_depth_findings_in,
    no_else_findings_in,
    render_nesting_depth,
    render_no_else,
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

# The real report writes the em dash as `&#x2014;`; the reader gets the decoded message from the parser.
DEPTH_ERROR = (
    '    <error line="{line}" column="5" severity="warning" '
    'message="nests control flow {depth} levels deep &#x2014; allowed is 2." '
    'source="detekt.NestedControlFlowDepth" />'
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


def _report(root: Path, name: str, file: str, errors: list[str]) -> Path:
    path = root / name
    path.write_text(REPORT.format(file=file, errors="\n".join(errors)), encoding="utf-8")
    return path


def _no_else_error(line: int, kind: str) -> str:
    return ERROR.format(line=line, kind=kind)


def _depth_error(line: int, depth: int) -> str:
    return DEPTH_ERROR.format(line=line, depth=depth)


def _baseline(root: Path, name: str, ids: list[str]) -> Path:
    path = root / name
    path.write_text(BASELINE.format(ids="\n".join(f"    <ID>{i}</ID>" for i in ids)), encoding="utf-8")
    return path


class NoElseFindingsInTest(unittest.TestCase):
    def test_reads_the_if_keyword_and_the_when_entry(self) -> None:
        root = _tree({})
        report = _report(
            root,
            "debug.xml",
            "app/src/main/java/com/jupydroid/app/A.kt",
            [_no_else_error(10, "`else` keyword"), _no_else_error(20, "`else ->` entry")],
        )

        found = no_else_findings_in(report)

        self.assertEqual(
            found,
            [
                Finding("app/src/main/java/com/jupydroid/app/A.kt", 10, 5, "if"),
                Finding("app/src/main/java/com/jupydroid/app/A.kt", 20, 5, "when"),
            ],
        )

    def test_ignores_other_rules(self) -> None:
        root = _tree({})
        path = _report(root, "debug.xml", "app/src/main/java/A.kt", [_depth_error(3, 3)])

        self.assertEqual(no_else_findings_in(path), [])


class NestingDepthFindingsInTest(unittest.TestCase):
    def test_reads_the_depth_the_message_states(self) -> None:
        root = _tree({})
        report = _report(
            root,
            "debug.xml",
            "app/src/main/java/com/jupydroid/app/A.kt",
            [_depth_error(10, 3), _depth_error(40, 7)],
        )

        found = nesting_depth_findings_in(report)

        self.assertEqual(
            found,
            [
                DepthFinding("app/src/main/java/com/jupydroid/app/A.kt", 10, 5, 3),
                DepthFinding("app/src/main/java/com/jupydroid/app/A.kt", 40, 5, 7),
            ],
        )

    def test_ignores_other_rules(self) -> None:
        root = _tree({})
        path = _report(root, "debug.xml", "app/src/main/java/A.kt", [_no_else_error(3, "`else` keyword")])

        self.assertEqual(nesting_depth_findings_in(path), [])

    def test_a_depth_finding_with_no_depth_fails_loudly(self) -> None:
        root = _tree({})
        path = _report(
            root,
            "debug.xml",
            "app/src/main/java/A.kt",
            [
                '    <error line="3" column="5" severity="warning" '
                'message="nests control flow." source="detekt.NestedControlFlowDepth" />'
            ],
        )

        with self.assertRaises(ValueError) as raised:
            nesting_depth_findings_in(path)

        self.assertIn("nests control flow.", str(raised.exception))
        self.assertIn("nests control flow <n> levels deep", str(raised.exception))


class UniqueTest(unittest.TestCase):
    def test_one_finding_read_from_two_reports_is_counted_once(self) -> None:
        one = Finding("app/src/main/java/A.kt", 10, 5, "if")
        deep = DepthFinding("app/src/main/java/A.kt", 10, 5, 3)

        self.assertEqual(unique([one, one]), [one])
        self.assertEqual(unique([deep, deep]), [deep])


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

    def test_nesting_depth_findings_count_the_same_way(self) -> None:
        findings = [
            DepthFinding("app/src/main/java/A.kt", 1, 1, 4),
            DepthFinding("app/src/androidTest/java/B.kt", 2, 1, 3),
        ]

        self.assertEqual(counts_by_unit(findings), {(":app", "main"): 1, (":app", "androidTest"): 1})


class DepthHistogramTest(unittest.TestCase):
    def test_counts_each_depth_ascending(self) -> None:
        findings = [
            DepthFinding("app/src/main/java/A.kt", 1, 1, 4),
            DepthFinding("app/src/main/java/A.kt", 2, 1, 3),
            DepthFinding("app/src/main/java/A.kt", 3, 1, 3),
        ]

        self.assertEqual(list(depth_histogram(findings).items()), [(3, 2), (4, 1)])

    def test_an_empty_census_has_no_depth(self) -> None:
        self.assertEqual(depth_histogram([]), {})


class BaselineIdsTest(unittest.TestCase):
    def test_counts_only_no_else_ids(self) -> None:
        root = _tree({})
        path = _baseline(
            root,
            "detekt-baseline-debug.xml",
            ["NoElse:A.kt:else", "LongMethod:A.kt:run", "NoElse:B.kt:else -&gt; 0"],
        )

        self.assertEqual(baseline_ids([path], "NoElse"), ["NoElse:A.kt:else", "NoElse:B.kt:else -> 0"])

    def test_counts_only_the_rule_named_and_not_one_mentioning_it(self) -> None:
        root = _tree({})
        path = _baseline(
            root,
            "detekt-baseline-debug.xml",
            [
                "NestedControlFlowDepth:A.kt:run",
                "NestedControlFlowDepth:B.kt:draw",
                "NestedControlFlowDepthReport:C.kt:run",
                "OneDotPerExpression:NestedControlFlowDepthTest.kt:found.single()",
                "NoElse:C.kt:else",
            ],
        )

        self.assertEqual(
            baseline_ids([path], "NestedControlFlowDepth"),
            ["NestedControlFlowDepth:A.kt:run", "NestedControlFlowDepth:B.kt:draw"],
        )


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

    def test_prints_both_censuses_and_how_many_reports_it_read(self) -> None:
        root = _tree(
            {
                "app/build/reports/detekt/debug.xml": REPORT.format(
                    file="app/src/main/java/A.kt",
                    errors="\n".join([_no_else_error(3, "`else` keyword"), _depth_error(9, 3)]),
                )
            }
        )
        out, errors = StringIO(), StringIO()

        status = run(root, out, errors)

        self.assertEqual(status, 0)
        self.assertEqual(errors.getvalue(), "")
        self.assertIn("total: 1 leaves", out.getvalue())
        self.assertIn("total: 1 findings", out.getvalue())
        self.assertIn("depth histogram:", out.getvalue())
        self.assertIn("reports read: 1", out.getvalue())

    def test_a_census_with_no_depth_finding_prints_an_empty_histogram(self) -> None:
        root = _tree({"app/build/reports/detekt/debug.xml": REPORT.format(file="A.kt", errors="")})
        out, errors = StringIO(), StringIO()

        status = run(root, out, errors)

        self.assertEqual(status, 0)
        self.assertEqual(errors.getvalue(), "")
        self.assertIn("total: 0 findings", out.getvalue())
        self.assertIn("depth histogram: empty", out.getvalue())


class RenderNoElseTest(unittest.TestCase):
    def test_an_empty_census_prints_zero_everywhere(self) -> None:
        text = render_no_else([], [])

        self.assertIn("total", text)
        self.assertIn(" 0 ", text)
        self.assertIn("baseline NoElse ids: 0", text)

    def test_prints_the_unit_and_the_kinds(self) -> None:
        text = render_no_else([Finding("app/src/main/java/A.kt", 1, 1, "when")], ["NoElse:A.kt:else"])

        self.assertIn(":app", text)
        self.assertIn("main", text)
        self.assertIn("when-else 1", text)
        self.assertIn("baseline NoElse ids: 1", text)


class RenderNestingDepthTest(unittest.TestCase):
    def test_an_empty_census_prints_zero_and_an_empty_histogram(self) -> None:
        text = render_nesting_depth([], [])

        self.assertIn("total: 0 findings", text)
        self.assertIn("depth histogram: empty", text)
        self.assertIn("baseline NestedControlFlowDepth ids: 0", text)

    def test_prints_the_unit_the_total_the_histogram_and_the_baseline_ids(self) -> None:
        findings = [
            DepthFinding("app/src/main/java/A.kt", 1, 1, 3),
            DepthFinding("app/src/main/java/B.kt", 2, 1, 3),
            DepthFinding("extensions/ai/src/main/java/C.kt", 3, 1, 5),
        ]

        text = render_nesting_depth(findings, ["NestedControlFlowDepth:A.kt:run", "NestedControlFlowDepth:B.kt:draw"])

        self.assertIn(":app", text)
        self.assertIn(":extensions:ai", text)
        self.assertIn("main", text)
        self.assertIn("total: 3 findings", text)
        self.assertIn("depth 3: 2", text)
        self.assertIn("depth 5: 1", text)
        self.assertIn("baseline NestedControlFlowDepth ids: 2", text)


if __name__ == "__main__":
    unittest.main()
