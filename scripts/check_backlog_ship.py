#!/usr/bin/env python3
"""Enforces the backlog's pointer and PRD lifecycle invariants (ADR-0001).

Three checks run on every commit that touches the ledger or a PRD directory, and in CI:
- at most one row carries the next-work marker, and never a shipped row;
- no tracked PRD file stays on disk once its row is marked shipped;
- when a staged diff flips a row to shipped in a non-shallow clone, a PRD file for that
  row must have existed in git history and must no longer be present in the tree.

Usage:
    uv run --locked python scripts/check_backlog_ship.py

Tests in check_backlog_ship_test.py.
"""

from __future__ import annotations

import re
import subprocess
import sys
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path

from check_markdown_links import tracked_files
from git_environment import environment_without_git

ROOT = Path(__file__).resolve().parent.parent
BACKLOG_REL = "docs/backlog.md"
PRD_PREFIX = "docs/prd/"
PRD_TEMPLATE = "docs/prd/_TEMPLATE.md"
NEXT_MARKER = "← next"

ROW_ID_PATTERN = re.compile(r"^`([A-Z]+-\d+)`$")
PRD_ID_PATTERN = re.compile(r"^docs/prd/([A-Z]+-\d+)-.*\.md$")
UNESCAPED_PIPE = re.compile(r"(?<!\\)\|")


@dataclass(frozen=True)
class BacklogRow:
    """One parsed row of the milestone ledger."""

    item_id: str
    state_cell: str
    is_shipped: bool
    is_next: bool
    line_number: int


def parse_backlog_rows(markdown: str) -> list[BacklogRow]:
    """Extract every ledger row with an item identifier from the markdown table."""
    rows: list[BacklogRow] = []
    for line_number, line in enumerate(markdown.splitlines(), start=1):
        row = _parse_row(line, line_number)
        if row is not None:
            rows.append(row)
    return rows


def _parse_row(line: str, line_number: int) -> BacklogRow | None:
    if not line.startswith("|"):
        return None
    cells = [cell.strip() for cell in UNESCAPED_PIPE.split(line)[1:-1]]
    if len(cells) < 4:
        return None
    match = ROW_ID_PATTERN.match(cells[0])
    if match is None:
        return None
    state_cell = cells[2]
    return BacklogRow(
        item_id=match.group(1),
        state_cell=state_cell,
        is_shipped=state_cell.startswith("shipped"),
        is_next=NEXT_MARKER in state_cell,
        line_number=line_number,
    )


def next_marker_problems(rows: Iterable[BacklogRow]) -> list[str]:
    """Problems with the next-work marker: more than one marked row, or a shipped row marked."""
    marked = [row for row in rows if row.is_next]
    problems: list[str] = []
    if len(marked) > 1:
        names = ", ".join(f"{row.item_id} (line {row.line_number})" for row in marked)
        problems.append(f"multiple rows carry {NEXT_MARKER!r}: {names}; expected at most one")
    for row in marked:
        if row.is_shipped:
            problems.append(
                f"{row.item_id} (line {row.line_number}) is shipped and still carries {NEXT_MARKER!r}",
            )
    return problems


def dangling_prd_problems(rows: Iterable[BacklogRow], tracked: Iterable[str]) -> list[str]:
    """Every tracked PRD file whose item is already marked shipped (ADR-0001)."""
    shipped_ids = {row.item_id for row in rows if row.is_shipped}
    problems: list[str] = []
    for path in sorted(tracked):
        if path == PRD_TEMPLATE or not path.startswith(PRD_PREFIX):
            continue
        match = PRD_ID_PATTERN.match(path)
        if match is not None and match.group(1) in shipped_ids:
            problems.append(f"{path}: PRD still tracked although {match.group(1)} is marked shipped (ADR-0001)")
    return problems


def _git_output(root: Path, *arguments: str) -> str | None:
    completed = subprocess.run(
        ["git", "-C", str(root), *arguments],
        env=environment_without_git(),
        capture_output=True,
        text=True,
        check=False,
    )
    if completed.returncode != 0:
        return None
    return completed.stdout


def _newly_shipped_staged_ids(root: Path) -> list[str]:
    head_text = _git_output(root, "show", f"HEAD:{BACKLOG_REL}")
    staged_text = _git_output(root, "show", f":{BACKLOG_REL}")
    if head_text is None or staged_text is None:
        return []
    was_shipped = {row.item_id for row in parse_backlog_rows(head_text) if row.is_shipped}
    now_shipped = [row.item_id for row in parse_backlog_rows(staged_text) if row.is_shipped]
    return [item_id for item_id in now_shipped if item_id not in was_shipped]


def _history_tips(root: Path) -> list[str]:
    # A merge in progress stages the other side's rows, whose PRDs were committed only on that side.
    merging = _git_output(root, "rev-parse", "-q", "--verify", "MERGE_HEAD")
    return ["HEAD", "MERGE_HEAD"] if merging else ["HEAD"]


def _prd_ever_existed(root: Path, item_id: str) -> bool:
    # --full-history: a PRD opened and deleted inside a merged branch leaves the path unchanged
    # across the merge, and the default history simplification prunes that branch.
    tips = _history_tips(root)
    pathspec = f"{PRD_PREFIX}{item_id}-*"
    output = _git_output(root, "log", "--full-history", "-n", "1", "--format=%H", *tips, "--", pathspec)
    return bool(output and output.strip())


def _is_shallow(root: Path) -> bool:
    return (_git_output(root, "rev-parse", "--is-shallow-repository") or "").strip() == "true"


def missing_prd_history_problems(root: Path) -> list[str]:
    """Rows flipped to shipped in the staged index whose PRD was never committed in git history."""
    if _is_shallow(root):
        return []
    problems: list[str] = []
    for item_id in _newly_shipped_staged_ids(root):
        if not _prd_ever_existed(root, item_id):
            problems.append(
                f"{item_id}: marked shipped with no {PRD_PREFIX}{item_id}-*.md ever committed in git history",
            )
    return problems


def check_repository(root: Path = ROOT) -> list[str]:
    """Run every backlog and PRD lifecycle invariant against `root`."""
    backlog_path = root / BACKLOG_REL
    if not backlog_path.is_file():
        return [f"{BACKLOG_REL}: missing"]
    rows = parse_backlog_rows(backlog_path.read_text(encoding="utf-8"))
    tracked = tracked_files(root)
    return next_marker_problems(rows) + dangling_prd_problems(rows, tracked) + missing_prd_history_problems(root)


def main() -> int:
    """Exit 1 naming each backlog or PRD lifecycle problem; 0 when clean."""
    problems = check_repository(ROOT)
    for problem in problems:
        print(problem)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
