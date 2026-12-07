#!/usr/bin/env python3
"""Pins `read_space_size_row.py` on a real home dump and on the labels the formatter can draw."""

from __future__ import annotations

import contextlib
import io
import pathlib
import unittest

from read_space_size_row import label_bytes, label_window, main, refusal, row_size

TESTDATA = pathlib.Path(__file__).parent / "testdata" / "space-size-row"
HOME = (TESTDATA / "home.xml").read_text()

# The reading the tablet's base tree summed to when the row was captured: 41,902 regular files.
BASE_BYTES = 1_002_268_826


class TheLabelTest(unittest.TestCase):
    def test_one_decimal_of_a_unit_is_its_bytes(self) -> None:
        self.assertEqual(round(955.8 * 1024 * 1024), label_bytes("955.8 MB"))

    def test_whole_bytes_carry_no_fraction(self) -> None:
        self.assertEqual(512, label_bytes("512 B"))
        self.assertEqual(0, label_bytes("0 B"))

    def test_a_window_is_half_of_the_last_digit_either_side(self) -> None:
        low, high = label_window("1.0 GB")

        self.assertEqual(1_073_741_824, (low + high) // 2)
        self.assertLessEqual(low, 1_073_688_136)
        self.assertGreaterEqual(high, 1_073_795_512)

    def test_the_tablets_row_holds_its_disk_reading(self) -> None:
        low, high = label_window("955.8 MB")

        self.assertLessEqual(low, BASE_BYTES)
        self.assertGreaterEqual(high, BASE_BYTES)

    def test_a_label_outside_the_readings_window_is_refused_naming_both(self) -> None:
        with self.assertRaises(ValueError) as caught:
            label_window("3.1 ZB")

        self.assertIn("3.1 ZB", str(caught.exception))
        self.assertIn("KB|MB|GB|TB", str(caught.exception))


class TheRowTest(unittest.TestCase):
    def test_the_rows_id_line_is_what_a_person_reads(self) -> None:
        row = row_size(HOME, "base")

        self.assertEqual("base · Yesterday · 955.8 MB", row.meta_line)
        self.assertEqual("955.8 MB", row.label)

    def test_the_row_is_the_one_whose_id_line_names_the_space(self) -> None:
        row = row_size(HOME, "space-1")

        self.assertEqual("space-1 · 4d ago · 1.0 GB", row.meta_line)

    def test_a_dump_without_that_row_names_the_id_and_the_lines_it_found(self) -> None:
        with self.assertRaises(ValueError) as caught:
            row_size(HOME, "space-9")

        self.assertIn("space-9", str(caught.exception))
        self.assertIn("base · Yesterday · 955.8 MB", str(caught.exception))

    def test_a_row_still_being_weighed_names_the_shape_a_size_has(self) -> None:
        with self.assertRaises(ValueError) as caught:
            row_size(HOME.replace(" · 955.8 MB", ""), "base")

        self.assertIn("base · Yesterday", str(caught.exception))
        self.assertIn("955.8 MB", str(caught.exception))


class TheRefusalTest(unittest.TestCase):
    def test_a_reading_inside_the_label_is_no_refusal(self) -> None:
        self.assertIsNone(refusal(row_size(HOME, "base"), BASE_BYTES))

    def test_a_reading_outside_the_label_is_refused_naming_both(self) -> None:
        sentence = refusal(row_size(HOME, "base"), 1_000_000_000)

        self.assertIsNotNone(sentence)
        self.assertIn("955.8 MB", str(sentence))
        self.assertIn("1000000000", str(sentence))


class TheCommandTest(unittest.TestCase):
    def test_a_matching_reading_prints_the_line_and_exits_zero(self) -> None:
        out = io.StringIO()

        with contextlib.redirect_stdout(out):
            status = main(["read_space_size_row.py", "--dump", str(TESTDATA / "home.xml"), "--space", "base"])

        self.assertEqual(0, status)
        self.assertIn("955.8 MB", out.getvalue())

    def test_a_mismatch_exits_one_with_the_refusal(self) -> None:
        err = io.StringIO()

        with contextlib.redirect_stderr(err):
            status = main(
                [
                    "read_space_size_row.py",
                    "--dump",
                    str(TESTDATA / "home.xml"),
                    "--space",
                    "base",
                    "--bytes",
                    "1000000000",
                ]
            )

        self.assertEqual(1, status)
        self.assertIn("1000000000", err.getvalue())


if __name__ == "__main__":
    unittest.main()
