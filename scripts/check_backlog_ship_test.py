#!/usr/bin/env python3
"""Unit and repository tests for the backlog-ship gate (ADR-0001)."""

from __future__ import annotations

import subprocess
import tempfile
import unittest
from pathlib import Path

import check_backlog_ship as gate
from git_environment import environment_without_git


def _row(item_id: str, state: str) -> str:
    return f"| `{item_id}` | Capability text | {state} | — | — |\n"


def _table(*rows: str) -> str:
    header = "| Id | Capability | State | PRD | Closes |\n|---|---|---|---|---|\n"
    return header + "".join(rows)


def _git(repo: Path, *args: str) -> str:
    completed = subprocess.run(
        ["git", "-C", str(repo), *args],
        check=True,
        capture_output=True,
        text=True,
        env=environment_without_git(),
    )
    return completed.stdout


def _init_repo(repo: Path) -> None:
    _git(repo, "init")
    _git(repo, "config", "user.email", "test@example.com")
    _git(repo, "config", "user.name", "Test User")


class ParseBacklogRowsTest(unittest.TestCase):
    def test_parses_shipped_open_and_next_rows(self) -> None:
        text = _table(
            _row("JD-001", "shipped"),
            _row("JD-002", "open ← next"),
            _row("OPS-003", "partial"),
        )
        rows = gate.parse_backlog_rows(text)
        self.assertEqual(["JD-001", "JD-002", "OPS-003"], [row.item_id for row in rows])
        self.assertTrue(rows[0].is_shipped)
        self.assertFalse(rows[0].is_next)
        self.assertFalse(rows[1].is_shipped)
        self.assertTrue(rows[1].is_next)
        self.assertFalse(rows[2].is_shipped)

    def test_parses_rows_containing_escaped_pipes_in_capability_text(self) -> None:
        text = _table("| `JD-105` | Symbols `&`, `\\|`, `~` | shipped | — | — |\n")
        rows = gate.parse_backlog_rows(text)
        self.assertEqual(1, len(rows))
        self.assertEqual("JD-105", rows[0].item_id)
        self.assertTrue(rows[0].is_shipped)


class NextMarkerTest(unittest.TestCase):
    def test_accepts_a_single_open_next_marker(self) -> None:
        rows = gate.parse_backlog_rows(_table(_row("JD-001", "shipped"), _row("JD-002", "open ← next")))
        self.assertEqual([], gate.next_marker_problems(rows))

    def test_rejects_multiple_next_markers(self) -> None:
        rows = gate.parse_backlog_rows(_table(_row("JD-001", "open ← next"), _row("JD-002", "open ← next")))
        problems = gate.next_marker_problems(rows)
        self.assertEqual(1, len(problems))
        self.assertIn("JD-001", problems[0])
        self.assertIn("JD-002", problems[0])

    def test_rejects_next_marker_on_a_shipped_row(self) -> None:
        rows = gate.parse_backlog_rows(_table(_row("JD-001", "shipped ← next")))
        problems = gate.next_marker_problems(rows)
        self.assertEqual(1, len(problems))
        self.assertIn("JD-001", problems[0])


class DanglingPrdTest(unittest.TestCase):
    def test_allows_template_and_prd_for_non_shipped_item(self) -> None:
        rows = gate.parse_backlog_rows(_table(_row("OPS-022", "partial"), _row("JD-001", "shipped")))
        tracked = ["docs/prd/_TEMPLATE.md", "docs/prd/OPS-022-release-docs.md"]
        self.assertEqual([], gate.dangling_prd_problems(rows, tracked))

    def test_rejects_prd_left_behind_after_item_ships(self) -> None:
        rows = gate.parse_backlog_rows(_table(_row("JD-001", "shipped")))
        tracked = ["docs/prd/_TEMPLATE.md", "docs/prd/JD-001-left-behind.md"]
        problems = gate.dangling_prd_problems(rows, tracked)
        self.assertEqual(1, len(problems))
        self.assertIn("JD-001-left-behind.md", problems[0])


class NewlyShippedHistoryTest(unittest.TestCase):
    def test_rejects_shipping_a_row_whose_prd_was_never_committed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            _init_repo(repo)
            backlog = repo / "docs" / "backlog.md"
            backlog.parent.mkdir(parents=True)
            backlog.write_text(_table(_row("JD-900", "open ← next")), encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "chore: seed backlog")

            backlog.write_text(_table(_row("JD-900", "shipped")), encoding="utf-8")
            _git(repo, "add", "docs/backlog.md")

            problems = gate.check_repository(repo)
            self.assertEqual(1, len(problems))
            self.assertIn("JD-900", problems[0])

    def test_accepts_shipping_a_row_whose_prd_was_created_and_deleted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            _init_repo(repo)
            backlog = repo / "docs" / "backlog.md"
            prd = repo / "docs" / "prd" / "JD-901-example.md"
            prd.parent.mkdir(parents=True)
            backlog.write_text(_table(_row("JD-901", "open ← next")), encoding="utf-8")
            prd.write_text("# example\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "docs: open item with prd")

            prd.unlink()
            backlog.write_text(_table(_row("JD-901", "shipped")), encoding="utf-8")
            _git(repo, "add", "-A")

            self.assertEqual([], gate.check_repository(repo))

    def test_accepts_shipping_when_prd_was_deleted_in_the_preceding_commit(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            _init_repo(repo)
            backlog = repo / "docs" / "backlog.md"
            prd = repo / "docs" / "prd" / "JD-902-example.md"
            prd.parent.mkdir(parents=True)
            backlog.write_text(_table(_row("JD-902", "open ← next")), encoding="utf-8")
            prd.write_text("# example\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "docs: open item with prd")

            prd.unlink()
            _git(repo, "add", "-A")
            _git(repo, "commit", "-m", "docs: delete prd on close")

            backlog.write_text(_table(_row("JD-902", "shipped")), encoding="utf-8")
            _git(repo, "add", "docs/backlog.md")

            self.assertEqual([], gate.check_repository(repo))

    def test_accepts_a_merge_whose_shipped_row_has_its_prd_on_the_merged_side(self) -> None:
        # A merge stages the other side's shipped row, and the PRD that row deleted was committed
        # only on that side, so HEAD's history alone never shows it.
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            _init_repo(repo)
            backlog = repo / "docs" / "backlog.md"
            prd = repo / "docs" / "prd" / "JD-903-example.md"
            backlog.parent.mkdir(parents=True)
            backlog.write_text(_table(_row("JD-903", "open ← next")), encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "chore: seed backlog")
            _git(repo, "branch", "-M", "trunk")
            _git(repo, "switch", "-c", "feature")
            (repo / "notes.txt").write_text("feature work\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "feat: unrelated work")

            _git(repo, "switch", "trunk")
            prd.parent.mkdir(parents=True)
            prd.write_text("# example\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "docs: open item with prd")
            prd.unlink()
            backlog.write_text(_table(_row("JD-903", "shipped")), encoding="utf-8")
            _git(repo, "add", "-A")
            _git(repo, "commit", "-m", "docs: item ships")

            _git(repo, "switch", "feature")
            _git(repo, "merge", "--no-commit", "--no-ff", "trunk")

            self.assertEqual([], gate.check_repository(repo))

    def test_accepts_a_row_whose_prd_lived_and_died_inside_a_merged_branch(self) -> None:
        # A pull request opens and deletes its PRD on its own branch; merged with --no-ff, the path
        # is unchanged across the merge, so git log's default history simplification hides it.
        with tempfile.TemporaryDirectory() as tmp:
            repo = Path(tmp)
            _init_repo(repo)
            backlog = repo / "docs" / "backlog.md"
            prd = repo / "docs" / "prd" / "JD-904-example.md"
            backlog.parent.mkdir(parents=True)
            backlog.write_text(_table(_row("JD-904", "open ← next")), encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "chore: seed backlog")
            _git(repo, "branch", "-M", "trunk")
            _git(repo, "switch", "-c", "feature")
            (repo / "notes.txt").write_text("feature work\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "feat: unrelated work")

            _git(repo, "switch", "-c", "pull-request", "trunk")
            prd.parent.mkdir(parents=True)
            prd.write_text("# example\n", encoding="utf-8")
            _git(repo, "add", ".")
            _git(repo, "commit", "-m", "docs: open item with prd")
            prd.unlink()
            backlog.write_text(_table(_row("JD-904", "shipped")), encoding="utf-8")
            _git(repo, "add", "-A")
            _git(repo, "commit", "-m", "docs: item ships")
            _git(repo, "switch", "trunk")
            _git(repo, "merge", "--no-ff", "-m", "Merge pull-request", "pull-request")

            _git(repo, "switch", "feature")
            _git(repo, "merge", "--no-commit", "--no-ff", "trunk")

            self.assertEqual([], gate.check_repository(repo))


class LiveRepositoryTest(unittest.TestCase):
    def test_live_repository_passes_the_gate(self) -> None:
        self.assertEqual([], gate.check_repository(gate.ROOT))


if __name__ == "__main__":
    unittest.main()
