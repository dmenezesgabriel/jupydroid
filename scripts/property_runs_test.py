"""Tests for property_runs.py."""

from __future__ import annotations

import contextlib
import io
import os
import re
import tempfile
import unittest
from collections.abc import Callable
from pathlib import Path
from unittest import mock

from hypothesis import strategies as st
from property_runs import MAX_EXAMPLES, SEED_VARIABLE, STORAGE_VARIABLE, runs

_SEED_LINE = re.compile(rf"^{SEED_VARIABLE}=(\d+)$", re.MULTILINE)


def _failing_property(seen: list[int]) -> Callable[..., None]:
    """A property that fails on 5, recording every value it is given."""

    @runs(st.integers(0, 9))
    def check(self: unittest.TestCase, digit: int) -> None:
        seen.append(digit)
        self.assertNotEqual(5, digit, "5 was generated")

    return check


def _passing_property(seen: list[int]) -> Callable[..., None]:
    """A property that holds for every digit, recording every value it is given."""

    @runs(st.integers(0, 10**9))
    def check(self: unittest.TestCase, digit: int) -> None:
        seen.append(digit)
        self.assertGreaterEqual(digit, 0, f"{digit} is outside the drawn range")

    return check


def _run(case: unittest.TestCase, property_test: Callable[..., None]) -> str:
    """[property_test] called the way unittest calls a method, with its output returned."""
    output = io.StringIO()
    with contextlib.redirect_stdout(output):
        try:
            property_test(case)
        except AssertionError:
            pass
    return output.getvalue()


def _printed_seed(output: str) -> int:
    """The seed [output] names, or a failure saying what was printed instead."""
    line = _SEED_LINE.search(output)
    if line is None:
        raise AssertionError(f"no {SEED_VARIABLE}=<seed> line in {output!r}")
    return int(line.group(1))


class FailureReplaysFromItsSeedTest(unittest.TestCase):
    """What a failure must print, and what printing it must make possible.

    A failure in CI's log is the only copy of it, so the run has to name the seed that produced it.
    hypothesis prints a blob rather than a seed, which is why this module draws and prints one.
    """

    def test_a_failing_property_prints_the_seed_that_replays_the_same_input(self) -> None:
        with mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            seen: list[int] = []
            printed = _printed_seed(_run(self, _failing_property(seen)))

            replayed: list[int] = []
            os.environ[SEED_VARIABLE] = str(printed)
            replayed_output = _run(self, _failing_property(replayed))

        self.assertEqual(5, seen[-1], "the failure has to be the generated 5")
        self.assertEqual(5, replayed[-1], "the printed seed did not replay the failing input")
        self.assertEqual(printed, _printed_seed(replayed_output), "the replay has to print the seed it took")

    def test_a_passing_property_prints_no_seed(self) -> None:
        with mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            output = _run(self, _passing_property([]))

        self.assertEqual("", output.strip(), "a passing run has nothing to replay")

    def test_every_run_without_the_knob_draws_a_fresh_seed(self) -> None:
        """No seed is frozen as a default: a fresh one is what finds input no earlier run did."""
        with mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            printed = {_printed_seed(_run(self, _failing_property([]))) for _ in range(2)}

        self.assertEqual(2, len(printed), f"two runs printed one seed, {printed}, so the seed is not drawn per run")

    def test_a_failing_run_writes_no_example_database(self) -> None:
        """The seed is the replay; a stored example would be a second record, keyed to the test."""
        database = Path.cwd() / ".hypothesis" / "examples"
        existed = database.exists()
        with mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            _run(self, _failing_property([]))

        self.assertEqual(existed, database.exists(), f"a failing run wrote {database}")


class StorageStaysOutOfTheTreeTest(unittest.TestCase):
    """hypothesis's cache is tool state: a directory left in the checkout is a file every gate reads.

    `check_doc_citations.py` reads every file under `scripts/` for its comments, and an extensionless
    cache entry has no prose scanner - so a run that left `scripts/.hypothesis` behind failed the
    gate it had just passed. The cache lives in the system's scratch instead.
    """

    def test_the_cache_directory_is_outside_the_repository(self) -> None:
        storage = Path(os.environ[STORAGE_VARIABLE])
        repository = Path(__file__).resolve().parent

        self.assertFalse(storage.is_relative_to(repository), f"{storage} is inside {repository}")

    def test_a_run_leaves_no_hypothesis_directory_where_it_ran(self) -> None:
        with tempfile.TemporaryDirectory() as elsewhere, mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            previous = Path.cwd()
            os.chdir(elsewhere)
            try:
                _run(self, _passing_property([]))
            finally:
                os.chdir(previous)

            self.assertEqual([], [name for name in os.listdir(elsewhere) if name == ".hypothesis"])


class SeedKnobTest(unittest.TestCase):
    """`JUPYDROID_PROPERTY_SEED` is the one knob, and a value it cannot read is refused by name."""

    def test_a_seed_that_is_not_an_integer_is_refused_naming_the_value_and_the_shape(self) -> None:
        with mock.patch.dict(os.environ, {SEED_VARIABLE: "not-a-seed"}):
            with self.assertRaisesRegex(ValueError, f"{SEED_VARIABLE}='not-a-seed'.*decimal integer"):
                runs(st.integers())(lambda self, digit: None)

    def test_the_run_is_bounded_at_the_iteration_budget(self) -> None:
        """The budget is the property's, and the whole unit task pays it (ADR-0211)."""
        with mock.patch.dict(os.environ):
            os.environ.pop(SEED_VARIABLE, None)
            seen: list[int] = []
            _run(self, _passing_property(seen))

        self.assertEqual(MAX_EXAMPLES, len(seen), f"the run took {len(seen)} examples, not {MAX_EXAMPLES}")


if __name__ == "__main__":
    unittest.main()
