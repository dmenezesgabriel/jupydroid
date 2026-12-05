#!/usr/bin/env python3
"""Pins `read_ui_labels.py` on the UI dumps it will read."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from read_ui_labels import labels_of, main


def hierarchy(*nodes: str, size: str = "[0,0][1920,1200]") -> str:
    return (
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"
        f"<hierarchy rotation='1'><node bounds='{size}'>" + "".join(nodes) + "</node></hierarchy>"
    )


def node(text: str = "", description: str = "", bounds: str = "[0,0][10,10]") -> str:
    return f"<node text='{text}' content-desc='{description}' bounds='{bounds}' />"


class LabelsTest(unittest.TestCase):
    def test_labels_are_read_in_reading_order(self) -> None:
        dump = hierarchy(
            node(description="Tab: third", bounds="[0,40][100,80]"),
            node(description="Tab: first", bounds="[0,0][100,40]"),
            node(description="Tab: second", bounds="[120,0][220,40]"),
        )
        self.assertEqual(["Tab: first", "Tab: second", "Tab: third"], labels_of(dump, "Tab: "))

    def test_text_and_content_description_are_both_read(self) -> None:
        dump = hierarchy(
            node(text="Terminal", bounds="[0,0][100,40]"),
            node(description="Terminal input", bounds="[0,40][100,80]"),
        )
        self.assertEqual(["Terminal", "Terminal input"], labels_of(dump, "Terminal"))

    def test_a_label_that_does_not_start_with_the_prefix_is_not_read(self) -> None:
        dump = hierarchy(
            node(description="Tab strip", bounds="[0,0][100,40]"),
            node(description="Close tab: Launcher", bounds="[0,40][100,80]"),
            node(description="Tab: Launcher", bounds="[0,80][100,120]"),
        )
        self.assertEqual(["Tab: Launcher"], labels_of(dump, "Tab: "))

    def test_one_node_naming_the_same_label_twice_is_read_once(self) -> None:
        dump = hierarchy(node(text="Terminal", description="Terminal", bounds="[0,0][100,40]"))
        self.assertEqual(["Terminal"], labels_of(dump, "Terminal"))

    def test_no_match_is_an_empty_reading(self) -> None:
        self.assertEqual([], labels_of(hierarchy(node(description="Files")), "Tab: "))

    def test_a_malformed_bounds_box_names_the_node(self) -> None:
        dump = hierarchy(node(description="Tab: Launcher", bounds="not-a-box"))
        with self.assertRaises(ValueError) as caught:
            labels_of(dump, "Tab: ")
        self.assertIn("not-a-box", str(caught.exception))


class MainTest(unittest.TestCase):
    def test_main_prints_one_label_per_line(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "ui.xml"
            path.write_text(
                hierarchy(
                    node(description="Tab: first", bounds="[0,0][100,40]"),
                    node(description="Tab: second", bounds="[120,0][220,40]"),
                ),
                encoding="utf-8",
            )
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(path), "Tab: "])
        self.assertEqual(0, status)
        self.assertEqual("Tab: first\nTab: second\n", captured.getvalue())

    def test_a_missing_dump_names_the_path_it_expected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "absent.xml"
            with self.assertRaises(SystemExit) as caught:
                main([str(path), "Tab: "])
        self.assertIn(str(path), str(caught.exception))


if __name__ == "__main__":
    unittest.main()
