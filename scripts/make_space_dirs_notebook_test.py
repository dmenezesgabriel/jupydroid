#!/usr/bin/env python3
"""Pins `make_space_dirs_notebook.py` and the fixture it writes."""

from __future__ import annotations

import unittest

from make_space_dirs_notebook import FIXTURE_PATH, cell_source, notebook, notebook_bytes


class SourceTest(unittest.TestCase):
    def test_the_cell_runs_du_over_every_top_level_directory(self) -> None:
        source = cell_source()
        self.assertIn('subprocess.run(["du", "-sk", *paths]', source)
        self.assertIn('os.listdir("/")', source)

    def test_the_cell_skips_the_pseudo_filesystems(self) -> None:
        self.assertIn('SKIP = ("proc", "dev", "sys")', cell_source())

    def test_the_workspace_is_measured_by_its_own_name_not_as_the_whole_of_home(self) -> None:
        source = cell_source()
        self.assertIn('paths.remove("/home")', source)
        self.assertIn('[f"/home/{name}" for name in sorted(os.listdir("/home"))]', source)

    def test_the_count_precedes_the_du_output_and_the_end_marker_follows_it(self) -> None:
        source = cell_source()
        self.assertLess(source.index("SPACE-DIRS {len(paths)}"), source.index("subprocess.run"))
        self.assertLess(source.index("subprocess.run"), source.index("SPACE-DIRS-END"))


class NotebookTest(unittest.TestCase):
    def test_the_notebook_is_one_code_cell_with_no_outputs(self) -> None:
        cells = notebook()["cells"]
        self.assertEqual(1, len(cells))
        self.assertEqual("code", cells[0]["cell_type"])
        self.assertEqual([], cells[0]["outputs"])

    def test_the_notebook_keeps_the_python3_kernel_and_its_title(self) -> None:
        metadata = notebook()["metadata"]
        self.assertEqual("python3", metadata["kernelspec"]["name"])
        self.assertEqual("Space Directories", metadata["jupydroid"]["title"])

    def test_the_notebook_is_deterministic(self) -> None:
        self.assertEqual(notebook_bytes(), notebook_bytes())

    def test_the_committed_fixture_is_what_the_generator_writes(self) -> None:
        self.assertEqual(notebook_bytes(), FIXTURE_PATH.read_bytes())


if __name__ == "__main__":
    unittest.main()
