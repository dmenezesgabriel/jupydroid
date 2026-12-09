"""Properties over check_backlog_ship.py: every ledger, and the one marker it is allowed to carry.

Two things this gate decides are true of a whole class of documents rather than of the row a report
named: a row is where it says it is, and the pointer to the next item is unique. Neither is a parsing
trick - a ledger of fifty rows is edited by hand, and a marker that lands in the capability cell, an
escaped pipe that splits a row, or an item shipped with its PRD still tracked are all shapes the
example-level tests beside this file cannot enumerate (ADR-0211).

The generator writes a ledger of rows with ids, states and capabilities of its own, so the oracle is
what was drawn - never a second copy of the gate's own parsing.
"""

from __future__ import annotations

import unittest
from dataclasses import dataclass

from check_backlog_ship import PRD_TEMPLATE, dangling_prd_problems, next_marker_problems, parse_backlog_rows
from hypothesis import strategies as st
from property_runs import runs

#: The item-id prefixes the ledger uses. The gate's own pattern is any uppercase run, so one that is
#: not on today's ledger is drawn too.
PREFIXES = ("JD", "OPS", "AUD", "GAP", "JDX")

#: A row's state, before the next-work marker. `shipped` is the one the gate treats as closed.
STATES = ("open", "in-progress", "partial", "shipped")

#: What a capability cell may hold. The escaped pipe is the member that once split a row in three.
WORDS = ("symbols", "`&`", "`\\|`", "`~`", "and", "the", "row")

TABLE_HEADER = "| Id | Capability | State | PRD | Closes |"
TABLE_RULE = "|---|---|---|---|---|"


@dataclass(frozen=True)
class _LedgerRow:
    """One row as it was drawn: what its cells say, and the line the document puts it on."""

    item_id: str
    capability: str
    state: str
    marked: bool
    with_prd: bool
    line: int

    @property
    def state_cell(self) -> str:
        """The state cell's text: the marker follows the state, never replaces it."""
        return f"{self.state} ← next" if self.marked else self.state

    @property
    def prd_path(self) -> str:
        """Where an item's PRD would be tracked, whether or not this ledger's tree has it."""
        return f"docs/prd/{self.item_id}-example.md"


@st.composite
def _ledgers(draw: st.DrawFn) -> tuple[str, list[_LedgerRow]]:
    """A ledger document, and its rows with the line each sits on."""
    numbers = draw(st.lists(st.integers(min_value=1, max_value=999), unique=True, min_size=1, max_size=5))
    drawn = [
        _LedgerRow(
            item_id=f"{draw(st.sampled_from(PREFIXES))}-{number:03d}",
            capability=draw(st.lists(st.sampled_from(WORDS), min_size=1, max_size=3).map(" ".join)),
            state=draw(st.sampled_from(STATES)),
            marked=draw(st.booleans()),
            with_prd=draw(st.booleans()),
            line=0,
        )
        for number in numbers
    ]
    preamble = draw(st.integers(min_value=0, max_value=3))
    return _document(drawn, preamble)


def _document(drawn: list[_LedgerRow], preamble: int) -> tuple[str, list[_LedgerRow]]:
    """The document those rows spell, and the rows numbered by the lines they land on."""
    head = ["# Backlog", *[""] * preamble, TABLE_HEADER, TABLE_RULE]
    rows = [
        _LedgerRow(
            item_id=row.item_id,
            capability=row.capability,
            state=row.state,
            marked=row.marked,
            with_prd=row.with_prd,
            line=len(head) + index + 1,
        )
        for index, row in enumerate(drawn)
    ]
    text = "\n".join([*head, *(f"| `{row.item_id}` | {row.capability} | {row.state_cell} | — | — |" for row in rows)])
    return text + "\n", rows


def _tracked(rows: list[_LedgerRow]) -> list[str]:
    """What the tree would hold for those rows: a PRD where one was drawn, the template, and prose."""
    return [PRD_TEMPLATE, *(row.prd_path for row in rows if row.with_prd), "AGENTS.md"]


class ParsedRowTest(unittest.TestCase):
    """A row is where the document puts it, and says what its cells say."""

    @runs(_ledgers())
    def test_every_row_parses_back_to_its_id_state_and_line(self, ledger: tuple[str, list[_LedgerRow]]) -> None:
        text, expected = ledger
        found = [(row.item_id, row.state_cell, row.line_number) for row in parse_backlog_rows(text)]

        self.assertEqual([(row.item_id, row.state_cell, row.line) for row in expected], found, f"rows of {text!r}")


class NextMarkerTest(unittest.TestCase):
    """One pointer to the next item, and never on a row that has shipped."""

    @runs(_ledgers())
    def test_the_marker_is_a_problem_exactly_when_it_is_ambiguous_or_on_a_shipped_row(
        self, ledger: tuple[str, list[_LedgerRow]]
    ) -> None:
        text, rows = ledger
        marked = [row for row in rows if row.marked]
        shipped = [row for row in marked if row.state == "shipped"]
        expected = (1 if len(marked) > 1 else 0) + len(shipped)

        problems = next_marker_problems(parse_backlog_rows(text))

        self.assertEqual(expected, len(problems), f"problems of {text!r}: {problems}")
        for row in rows:
            if (len(marked) > 1 and row.marked) or (row.marked and row.state == "shipped"):
                self.assertTrue(any(row.item_id in problem for problem in problems), f"{row.item_id} in {problems}")


class DanglingPrdTest(unittest.TestCase):
    """A PRD still tracked for an item already marked shipped is the file ADR-0001 deletes."""

    @runs(_ledgers())
    def test_a_prd_is_dangling_exactly_when_its_item_shipped(self, ledger: tuple[str, list[_LedgerRow]]) -> None:
        text, rows = ledger
        tracked = _tracked(rows)
        expected = sorted(row.prd_path for row in rows if row.with_prd and row.state == "shipped")

        problems = dangling_prd_problems(parse_backlog_rows(text), tracked)

        self.assertEqual(expected, sorted({problem.split(":")[0] for problem in problems}), f"problems of {tracked}")


if __name__ == "__main__":
    unittest.main()
