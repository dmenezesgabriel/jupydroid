#!/usr/bin/env python3
"""What `read_runtime_growth` must say about the Space's directories across its cycles."""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from read_runtime_growth import cycles_of, files_of, report


def cell(run: int, pkgs: int, kinds: dict[str, int]) -> str:
    lines = ["SPACE-DIRS 2", f"{run}\t/run", f"{pkgs}\t/pkgs", "SPACE-DIRS-END"]
    lines.append(f"RUNTIME-FILES {sum(kinds.values())}")
    lines.append(f"RUNTIME-KINDS {len(kinds)}")
    lines.extend(f"RUNTIME-KIND {kind} {count}" for kind, count in kinds.items())
    lines.append("RUNTIME-FILES-END")
    return "\n".join(lines) + "\n"


class ReadRuntimeGrowthTest(unittest.TestCase):
    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self._tmp.name)

    def tearDown(self) -> None:
        self._tmp.cleanup()

    def cycle(self, number: int, run: int, pkgs: int, kinds: dict[str, int], ended: str = "stop") -> None:
        directory = self.root / f"cycle-{number}"
        directory.mkdir()
        (directory / "cell.txt").write_text(cell(run, pkgs, kinds), encoding="utf-8")
        (directory / "ended.txt").write_text(ended + "\n", encoding="utf-8")

    def test_each_path_is_a_series_and_the_growth_is_first_to_last(self) -> None:
        self.cycle(1, 108, 2946, {"kernel-ipc": 290, "jpserver": 5, "other": 1})
        self.cycle(2, 120, 2946, {"kernel-ipc": 295, "jpserver": 5, "other": 1})
        self.cycle(3, 108, 3000, {"kernel-ipc": 290}, ended="force-stop")

        printed = report(cycles_of(self.root))

        self.assertIn("/run", printed)
        self.assertIn("108/120/108", printed)
        self.assertIn("2946/2946/3000", printed)
        self.assertIn("+54", printed)

    def test_the_run_file_total_is_a_series_and_the_kinds_are_named(self) -> None:
        self.cycle(1, 108, 2946, {"kernel-ipc": 290, "jpserver": 5, "other": 1})
        self.cycle(2, 108, 2946, {"kernel-ipc": 296, "jpserver": 5, "other": 1})

        printed = report(cycles_of(self.root))

        self.assertIn("run/ files", printed)
        self.assertIn("296/302", printed)
        self.assertIn("290 kernel-ipc", printed)
        self.assertIn("+6", printed)

    def test_each_cycle_names_how_it_ended(self) -> None:
        self.cycle(1, 108, 2946, {"other": 1}, ended="stop")
        self.cycle(2, 108, 2946, {"other": 1}, ended="force-stop")

        printed = report(cycles_of(self.root))

        self.assertIn("cycle-1 stop", printed)
        self.assertIn("cycle-2 force-stop", printed)

    def test_a_cut_kind_block_fails_instead_of_under_reading(self) -> None:
        with self.assertRaisesRegex(ValueError, "RUNTIME-FILES-END"):
            files_of("RUNTIME-FILES 2\nRUNTIME-KINDS 1\nRUNTIME-KIND kernel-ipc 1\n")

    def test_kinds_that_do_not_add_up_to_the_total_are_refused(self) -> None:
        with self.assertRaisesRegex(ValueError, "add up to the total"):
            files_of("RUNTIME-FILES 2\nRUNTIME-KINDS 1\nRUNTIME-KIND kernel-ipc 1\nRUNTIME-FILES-END\n")

    def test_a_cycle_without_its_cell_output_names_the_file_it_wanted(self) -> None:
        (self.root / "cycle-1").mkdir()

        with self.assertRaisesRegex(ValueError, "cell.txt"):
            cycles_of(self.root)


if __name__ == "__main__":
    unittest.main()
