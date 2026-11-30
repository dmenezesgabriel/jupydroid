#!/usr/bin/env python3
"""Pins `ui_node_text.py` on a `uiautomator dump` holding a code cell."""

from __future__ import annotations

import pathlib
import subprocess
import tempfile
import unittest

from ui_node_text import text_of

DUMP = """\
<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="" bounds="[0,0][320,640]">
    <node index="0" text="display(Image(data=NOISE))" class="android.widget.EditText" bounds="[68,128][296,136]" />
    <node index="1" text="display(Image(data=NOISE))qqq" class="android.widget.EditText" bounds="[68,469][296,517]" />
    <node index="2" text="footprint run" class="android.widget.TextView" bounds="[16,900][304,930]" />
    <node index="3" text="display(Image(data=NOISE)) output" class="android.widget.TextView" bounds="[16,940][304,970]" />
  </node>
</hierarchy>
"""


class TextTest(unittest.TestCase):
    def test_the_first_node_containing_the_label_is_returned(self) -> None:
        self.assertEqual("display(Image(data=NOISE))", text_of(DUMP, "display(Image(data=NOISE))"))

    def test_a_label_that_gained_characters_is_found_by_its_prefix(self) -> None:
        self.assertEqual("display(Image(data=NOISE))qqq", text_of(DUMP, "qqq"))

    def test_a_label_that_is_not_there_names_itself(self) -> None:
        with self.assertRaises(LookupError) as caught:
            text_of(DUMP, "not in this dump")
        self.assertIn("not in this dump", str(caught.exception))

    def test_a_text_view_only_read_skips_the_edit_text_that_carries_the_same_source(self) -> None:
        self.assertEqual(
            "display(Image(data=NOISE)) output",
            text_of(DUMP, "display(Image(data=NOISE))", text_view_only=True),
        )

    def test_a_text_view_only_read_of_an_edit_text_only_label_finds_nothing(self) -> None:
        with self.assertRaises(LookupError) as caught:
            text_of(DUMP, "qqq", text_view_only=True)
        self.assertIn("qqq", str(caught.exception))


class MainTest(unittest.TestCase):
    def test_main_prints_the_text(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "dump.xml"
            path.write_text(DUMP, encoding="utf-8")
            completed = subprocess.run(
                ["python3", str(pathlib.Path(__file__).parent / "ui_node_text.py"), str(path), "qqq"],
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(0, completed.returncode)
        self.assertEqual("display(Image(data=NOISE))qqq", completed.stdout.strip())

    def test_main_takes_the_text_view_flag(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "dump.xml"
            path.write_text(DUMP, encoding="utf-8")
            completed = subprocess.run(
                ["python3", str(pathlib.Path(__file__).parent / "ui_node_text.py"), str(path), "qqq", "--text-view"],
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(1, completed.returncode)
        self.assertIn("qqq", completed.stderr)


if __name__ == "__main__":
    unittest.main()
