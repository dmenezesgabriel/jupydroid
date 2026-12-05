#!/usr/bin/env python3
"""What the runtime-growth notebook fixture must carry for its driver to read."""

from __future__ import annotations

import json
import unittest

from make_footprint_growth_notebook import CELL_LABEL, TITLE, notebook, notebook_bytes
from read_space_api import MARKER


class MakeFootprintGrowthNotebookTest(unittest.TestCase):
    def test_the_notebook_is_nbformat_4_5_with_the_app_title(self) -> None:
        fixture = notebook()

        self.assertEqual(4, fixture["nbformat"])
        self.assertEqual(5, fixture["nbformat_minor"])
        self.assertEqual(TITLE, fixture["metadata"]["jupydroid"]["title"])

    def test_one_cell_is_tapped_by_its_first_line(self) -> None:
        cells = notebook()["cells"]

        self.assertEqual(1, len(cells))
        self.assertTrue(cells[0]["source"][0].startswith(CELL_LABEL))

    def test_the_cell_prints_the_directory_and_file_blocks(self) -> None:
        source = "".join(notebook()["cells"][0]["source"])

        for marker in ("SPACE-DIRS", "SPACE-DIRS-END", "RUNTIME-FILES", "RUNTIME-FILES-END"):
            self.assertIn(marker, source)
        for path in ("/run", "/server-logs", "/pkgs", "/tmp"):
            self.assertIn(f'"{path}"', source)

    def test_the_cell_prints_the_api_line_and_three_profiles(self) -> None:
        source = "".join(notebook()["cells"][0]["source"])

        self.assertIn(MARKER, source)
        self.assertIn("-X", source)
        self.assertIn("importtime", source)
        self.assertIn("jupyter_server.serverapp", source)
        self.assertIn("jupyter_ai_acp_client", source)
        self.assertIn("(1, 2, 3)", source)
        self.assertIn("IMPORT-PROFILE-END", source)

    def test_the_cell_prints_when_this_run_started_beside_the_other_blocks(self) -> None:
        source = "".join(notebook()["cells"][0]["source"])

        self.assertIn('print(f"RUN-AT {int(time.time())}")', source)
        self.assertIn("import time", source)

    def test_the_cell_stamps_the_oldest_and_newest_entry_in_run(self) -> None:
        source = "".join(notebook()["cells"][0]["source"])

        self.assertIn("RUNTIME-OLDEST", source)
        self.assertIn("RUNTIME-NEWEST", source)
        self.assertIn("os.lstat", source)

    def test_the_fixture_bytes_are_canonical_and_parse_back(self) -> None:
        written = notebook_bytes()

        self.assertTrue(written.endswith(b"\n"))
        self.assertEqual(notebook(), json.loads(written))


if __name__ == "__main__":
    unittest.main()
