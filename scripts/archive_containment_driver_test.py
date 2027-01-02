#!/usr/bin/env python3
"""The archive-containment evidence reads the gnu payload where ADR-0238 put it.

The driver used to require `opt/gnu/python/bin/python3.12` inside the Space it created. ADR-0238
moved the shared, read-only gnu payload to `spaces/.gnu`, so the Space keeps only empty
placeholders and the interpreter exists under the shared store. Reading the old path fails every
run with "the overlay's CPython is missing from the Space" even when the start and the cell were
green.

    uv run --locked python -m unittest scripts.archive_containment_driver_test
"""

from __future__ import annotations

import pathlib
import unittest

DRIVER = pathlib.Path(__file__).resolve().parent / "archive-containment-demo-driver.sh"
SHARED_STORE = 'SHARED_GNU_STORE="files/spaces/.gnu"'
SPACE_INTERPRETER = "files/spaces/$SEALED/$GNU_INTERPRETER"


class ArchiveContainmentDriverTest(unittest.TestCase):
    def test_reads_the_interpreter_from_the_shared_gnu_store(self) -> None:
        text = DRIVER.read_text()
        self.assertIn(SHARED_STORE, text)
        self.assertNotIn(SPACE_INTERPRETER, text)
        self.assertNotIn('in_space -x "$GNU_INTERPRETER"', text)


if __name__ == "__main__":
    unittest.main()
