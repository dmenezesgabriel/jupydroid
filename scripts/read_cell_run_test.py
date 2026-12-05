#!/usr/bin/env python3
"""What `read_cell_run` must recover from a cell output's first line."""

from __future__ import annotations

import unittest

from read_cell_run import run_at_of


class ReadCellRunTest(unittest.TestCase):
    def test_the_epoch_is_read_from_the_marker_line(self) -> None:
        self.assertEqual(1764543600, run_at_of("RUN-AT 1764543600\nSPACE-API {}\n"))

    def test_output_before_the_marker_does_not_hide_it(self) -> None:
        self.assertEqual(7, run_at_of("a traceback line\nRUN-AT 7\n"))

    def test_the_last_marker_wins_when_an_older_output_is_still_above_it(self) -> None:
        """An app that appends rather than replaces must not pin the driver to the earlier run."""
        self.assertEqual(9, run_at_of("RUN-AT 7\nSPACE-API {}\nRUN-AT 9\nSPACE-API {}\n"))

    def test_no_marker_is_refused_with_the_shape_it_wanted(self) -> None:
        with self.assertRaisesRegex(ValueError, "RUN-AT"):
            run_at_of("SPACE-API {}\n")

    def test_a_marker_without_a_number_names_the_value(self) -> None:
        with self.assertRaisesRegex(ValueError, "RUN-AT now"):
            run_at_of("RUN-AT now\n")


if __name__ == "__main__":
    unittest.main()
