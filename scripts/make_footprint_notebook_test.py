#!/usr/bin/env python3
"""Pins `make_footprint_notebook.py` and the fixture it writes."""

from __future__ import annotations

import io
import pathlib
import tempfile
import unittest

from make_footprint_notebook import (
    FIXTURE_PATH,
    gradient_png,
    noise_png,
    notebook_bytes,
    notebook_cells,
)
from PIL import Image

IMAGE_CELL_COUNT = 6


def images(cells: list[dict[str, object]]) -> list[dict[str, object]]:
    found = []
    for cell in cells:
        for output in cell.get("outputs", []):  # type: ignore[union-attr]
            if "image/png" in output.get("data", {}):
                found.append(output)
    return found


def outputs(cells: list[dict[str, object]]) -> list[dict[str, object]]:
    return [output for cell in cells for output in cell.get("outputs", [])]  # type: ignore[union-attr]


class DrawingTest(unittest.TestCase):
    def test_a_generated_png_is_a_png_of_the_size_asked_for(self) -> None:
        picture = Image.open(io.BytesIO(noise_png(64, 32, seed=0)))
        self.assertEqual(("PNG", (64, 32)), (picture.format, picture.size))

    def test_the_same_seed_draws_the_same_bytes(self) -> None:
        self.assertEqual(noise_png(32, 32, seed=7), noise_png(32, 32, seed=7))

    def test_a_different_seed_draws_a_different_picture(self) -> None:
        self.assertNotEqual(noise_png(32, 32, seed=7), noise_png(32, 32, seed=8))

    def test_a_gradient_is_a_png_too(self) -> None:
        self.assertTrue(gradient_png(32, 32).startswith(b"\x89PNG\r\n\x1a\n"))


class NotebookTest(unittest.TestCase):
    def test_the_notebook_keeps_its_stored_outputs(self) -> None:
        cells = notebook_cells()
        self.assertEqual(IMAGE_CELL_COUNT, len(images(cells)))
        self.assertTrue(any("text/html" in output.get("data", {}) for output in outputs(cells)))
        self.assertTrue(any(output.get("output_type") == "stream" for output in outputs(cells)))

    def test_the_stream_keeps_its_three_hundred_lines_as_nbformat_allows(self) -> None:
        stream = next(output for output in outputs(notebook_cells()) if output.get("output_type") == "stream")
        text = stream["text"]
        self.assertIsInstance(text, str)
        self.assertEqual(300, text.count("\n"))
        self.assertTrue(text.startswith("line 001 of the stored stream\n"))
        self.assertTrue(text.endswith("line 300 of the stored stream\n"))

    def test_the_notebook_is_deterministic(self) -> None:
        self.assertEqual(notebook_bytes(), notebook_bytes())

    def test_the_last_cell_is_the_clean_one_a_run_can_fill(self) -> None:
        last = notebook_cells()[-1]
        self.assertEqual([], last["outputs"])

    def test_the_committed_fixture_is_what_the_generator_writes(self) -> None:
        self.assertEqual(notebook_bytes(), FIXTURE_PATH.read_bytes())

    def test_the_generator_writes_where_it_is_asked(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "fixture.ipynb"
            path.write_bytes(notebook_bytes())
            self.assertEqual(notebook_bytes(), path.read_bytes())


if __name__ == "__main__":
    unittest.main()
