#!/usr/bin/env python3
"""Pins `make_footprint_runtime_notebook.py` and the fixture it writes."""

from __future__ import annotations

import unittest

from make_footprint_runtime_notebook import FIXTURE_PATH, cell_source, notebook, notebook_bytes


class SourceTest(unittest.TestCase):
    def test_the_cell_announces_itself_and_prints_when_it_finishes(self) -> None:
        source = cell_source()
        self.assertIn("# footprint-runtime:", source)
        self.assertIn('print("footprint-runtime")', source)

    def test_the_comment_precedes_the_print_the_driver_waits_for(self) -> None:
        self.assertLess(cell_source().index("# footprint-runtime:"), cell_source().index('print("footprint-runtime")'))


class NotebookTest(unittest.TestCase):
    def test_the_notebook_is_one_code_cell_with_no_outputs(self) -> None:
        cells = notebook()["cells"]
        self.assertEqual(1, len(cells))
        self.assertEqual("code", cells[0]["cell_type"])
        self.assertEqual([], cells[0]["outputs"])

    def test_the_notebook_keeps_the_python3_kernel_and_its_title(self) -> None:
        metadata = notebook()["metadata"]
        self.assertEqual("python3", metadata["kernelspec"]["name"])
        self.assertEqual("Footprint Runtime", metadata["jupydroid"]["title"])

    def test_the_notebook_is_deterministic(self) -> None:
        self.assertEqual(notebook_bytes(), notebook_bytes())

    def test_the_committed_fixture_is_what_the_generator_writes(self) -> None:
        self.assertEqual(notebook_bytes(), FIXTURE_PATH.read_bytes())


if __name__ == "__main__":
    unittest.main()
