#!/usr/bin/env python3
"""Pins `ui_node_center.py` on a `uiautomator dump` tree."""

from __future__ import annotations

import pathlib
import subprocess
import tempfile
import unittest

from ui_node_center import bounds_of, center_of

DUMP = """\
<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
  <node index="0" text="" resource-id="" class="android.widget.FrameLayout" package="com.jupydroid.app" content-desc="" bounds="[0,0][1920,1200]">
    <node index="0" text="Run" resource-id="" class="android.widget.TextView" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[1686,189][1728,223]" />
    <node index="1" text="" resource-id="" class="android.view.View" package="com.jupydroid.app" content-desc="Open Base (base)" enabled="false" focused="false" bounds="[1750,176][1842,236]" />
    <node index="2" text="" resource-id="" class="android.view.View" package="com.jupydroid.app" content-desc="Run Base (base)" enabled="true" focused="false" bounds="[1663,176][1750,236]" />
    <node index="3" text="Footprint Notebook.ipynb" resource-id="" class="android.widget.TextView" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[207,428][523,468]" />
    <node index="4" text="off screen source" resource-id="" class="android.widget.EditText" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[883,1300][1884,1400]" />
    <node index="5" text="focused source" resource-id="" class="android.widget.EditText" package="com.jupydroid.app" content-desc="" enabled="true" focused="true" bounds="[883,809][1884,881]" />
    <node index="6" text="Delete" resource-id="" class="android.widget.TextView" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[597,461][702,511]" />
    <node index="7" text="Delete" resource-id="" class="android.widget.TextView" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[1238,658][1305,692]" />
    <node index="8" text="" resource-id="launcher-card-NEW_TERMINAL" class="android.view.View" package="com.jupydroid.app" content-desc="" enabled="true" focused="false" bounds="[860,624][1010,774]" />
  </node>
</hierarchy>
"""


class BoundsTest(unittest.TestCase):
    def test_a_bounds_box_reads_as_four_numbers(self) -> None:
        self.assertEqual((1686, 189, 1728, 223), bounds_of("[1686,189][1728,223]"))

    def test_a_malformed_box_names_what_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            bounds_of("[0,0]")
        self.assertIn("[x1,y1][x2,y2]", str(caught.exception))


class CenterTest(unittest.TestCase):
    def test_a_text_node_is_found_by_its_text(self) -> None:
        self.assertEqual((1707, 206), center_of(DUMP, "Run"))

    def test_a_content_description_is_found_the_same_way(self) -> None:
        self.assertEqual((1706, 206), center_of(DUMP, "Run Base (base)"))

    def test_a_disabled_node_is_skipped_when_enabled_is_required(self) -> None:
        self.assertIsNone(center_of(DUMP, "Open Base (base)", enabled_only=True))

    def test_an_enabled_node_is_returned_when_enabled_is_required(self) -> None:
        self.assertEqual((1707, 206), center_of(DUMP, "Run", enabled_only=True))

    def test_a_partial_label_finds_the_node(self) -> None:
        self.assertEqual((365, 448), center_of(DUMP, "Footprint Notebook"))

    def test_no_match_is_none(self) -> None:
        self.assertIsNone(center_of(DUMP, "Settings Base (base)"))

    def test_the_first_match_wins(self) -> None:
        twice = DUMP.replace("[1686,189][1728,223]", "[0,0][10,10]")
        self.assertEqual((5, 5), center_of(twice, "Run"))

    def test_a_focused_node_is_the_one_returned_when_focus_is_required(self) -> None:
        self.assertEqual((1383, 845), center_of(DUMP, "focused source", focused_only=True))

    def test_an_unfocused_node_is_skipped_when_focus_is_required(self) -> None:
        self.assertIsNone(center_of(DUMP, "off screen source", focused_only=True))

    def test_an_off_screen_node_is_skipped_when_on_screen_is_required(self) -> None:
        self.assertIsNone(center_of(DUMP, "off screen source", on_screen_only=True))

    def test_a_node_inside_the_screen_is_returned_when_on_screen_is_required(self) -> None:
        self.assertEqual((1383, 845), center_of(DUMP, "focused source", on_screen_only=True))

    def test_only_a_text_view_is_returned_when_that_class_is_required(self) -> None:
        self.assertIsNone(center_of(DUMP, "focused source", text_view_only=True))
        self.assertEqual((1707, 206), center_of(DUMP, "Run", text_view_only=True))

    def test_the_last_match_is_returned_when_it_is_asked_for(self) -> None:
        self.assertEqual((1271, 675), center_of(DUMP, "Delete", last=True))


class IdTest(unittest.TestCase):
    def test_a_node_is_found_by_its_resource_id(self) -> None:
        self.assertEqual((935, 699), center_of(DUMP, "launcher-card-NEW_TERMINAL", by_id=True))

    def test_an_id_is_not_what_a_label_lookup_reads(self) -> None:
        self.assertIsNone(center_of(DUMP, "launcher-card-NEW_TERMINAL"))

    def test_a_text_label_is_not_what_an_id_lookup_reads(self) -> None:
        self.assertIsNone(center_of(DUMP, "Run", by_id=True))


class MainTest(unittest.TestCase):
    def test_main_prints_the_center_for_a_dump_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "dump.xml"
            path.write_text(DUMP, encoding="utf-8")
            completed = subprocess.run(
                ["python3", str(pathlib.Path(__file__).parent / "ui_node_center.py"), str(path), "Run"],
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(0, completed.returncode)
        self.assertEqual("1707 206", completed.stdout.strip())

    def test_main_exits_one_when_no_node_matches(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "dump.xml"
            path.write_text(DUMP, encoding="utf-8")
            completed = subprocess.run(
                ["python3", str(pathlib.Path(__file__).parent / "ui_node_center.py"), str(path), "Not here"],
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(1, completed.returncode)
        self.assertIn("Not here", completed.stderr)

    def test_main_reads_a_resource_id_when_the_flag_says_so(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "dump.xml"
            path.write_text(DUMP, encoding="utf-8")
            completed = subprocess.run(
                [
                    "python3",
                    str(pathlib.Path(__file__).parent / "ui_node_center.py"),
                    str(path),
                    "launcher-card-NEW_TERMINAL",
                    "--id",
                ],
                capture_output=True,
                text=True,
                check=False,
            )
        self.assertEqual(0, completed.returncode)
        self.assertEqual("935 699", completed.stdout.strip())


if __name__ == "__main__":
    unittest.main()
