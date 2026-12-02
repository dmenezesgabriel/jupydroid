#!/usr/bin/env python3
"""What the runtime-freshness check must decide from a cycle's two readings."""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from check_runtime_freshness import CycleFreshness, EntryStamp, cycles_of, freshness_of, main, report


class CheckRuntimeFreshnessTest(unittest.TestCase):
    def setUp(self) -> None:
        self.root = pathlib.Path(self.enterContext(tempfile.TemporaryDirectory()))

    def cycle(self, name: str, start: int, oldest: int, newest: int) -> pathlib.Path:
        directory = self.root / name
        directory.mkdir()
        (directory / "START-EPOCH").write_text(f"START-EPOCH {start}\n", encoding="utf-8")
        (directory / "cell.txt").write_text(
            f"RUN-AT {newest}\nRUNTIME-OLDEST {oldest} kernel-abc-ipc-1\nRUNTIME-NEWEST {newest} jpserver-9.json\n",
            encoding="utf-8",
        )
        return directory

    def test_a_start_leaves_every_entry_at_or_after_its_own_epoch(self) -> None:
        self.cycle("cycle-1", start=100, oldest=100, newest=108)

        cycle = freshness_of(self.root / "cycle-1")

        self.assertFalse(cycle.stale)
        self.assertEqual(EntryStamp(epoch=100, name="kernel-abc-ipc-1"), cycle.oldest)
        self.assertEqual(EntryStamp(epoch=108, name="jpserver-9.json"), cycle.newest)

    def test_an_entry_older_than_the_start_is_stale(self) -> None:
        self.cycle("cycle-1", start=100, oldest=99, newest=108)

        self.assertTrue(freshness_of(self.root / "cycle-1").stale)

    def test_the_verdict_is_one_per_cycle_and_the_stale_one_is_exit_one(self) -> None:
        self.cycle("cycle-1", start=100, oldest=100, newest=108)
        self.cycle("cycle-2", start=200, oldest=150, newest=208)

        cycles = cycles_of(self.root)

        self.assertEqual(2, len(cycles))
        self.assertIn("cycle-1: start=100", report(cycles))
        self.assertIn("cycle-2: start=200 oldest=kernel-abc-ipc-1@150", report(cycles))
        self.assertEqual(1, main([str(self.root)]))

    def test_every_cycle_fresh_is_exit_zero(self) -> None:
        self.cycle("cycle-1", start=100, oldest=101, newest=108)
        self.cycle("cycle-2", start=200, oldest=200, newest=208)

        self.assertEqual(0, main([str(self.root)]))

    def test_a_cycle_without_a_start_epoch_names_the_file_it_wanted(self) -> None:
        directory = self.cycle("cycle-1", start=100, oldest=100, newest=108)
        (directory / "START-EPOCH").unlink()

        with self.assertRaisesRegex(ValueError, "START-EPOCH"):
            freshness_of(directory)

    def test_a_cycle_without_a_stamp_names_the_file_it_wanted(self) -> None:
        directory = self.cycle("cycle-1", start=100, oldest=100, newest=108)
        (directory / "cell.txt").write_text("RUN-AT 108\n", encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "RUNTIME-OLDEST"):
            freshness_of(directory)

    def test_a_stamp_without_a_name_is_refused(self) -> None:
        directory = self.cycle("cycle-1", start=100, oldest=100, newest=108)
        (directory / "cell.txt").write_text("RUNTIME-OLDEST 100 \nRUNTIME-NEWEST 108 x\n", encoding="utf-8")

        with self.assertRaisesRegex(ValueError, "epoch and name"):
            freshness_of(directory)

    def test_an_unusable_reading_is_exit_two_rather_than_a_verdict(self) -> None:
        self.assertEqual(2, main([str(self.root)]))
        self.assertEqual(2, main([]))

    def test_a_reading_can_be_built_by_hand(self) -> None:
        readings = [CycleFreshness("cycle-1", 10, EntryStamp(10, "a"), EntryStamp(11, "b"))]

        self.assertIn("older-than-start=0s fresh", report(readings))


if __name__ == "__main__":
    unittest.main()
