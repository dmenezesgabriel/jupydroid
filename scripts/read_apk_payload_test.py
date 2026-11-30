#!/usr/bin/env python3
"""Pins `read_apk_payload.py` on the APK it reads: groups, sizes and a subtree listing."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest
import zipfile

from read_apk_payload import group_of, main, prefix_report, read_apk, report

ENTRIES: tuple[tuple[str, bytes], ...] = (
    ("assets/spaces/base/rootfs-arm64-v8a.tzst", b"r" * 1000),
    ("assets/space-tools/docker.py", b"d" * 100),
    ("assets/space-tools/docker_test.py", b"t" * 50),
    ("classes.dex", b"c" * 200),
    ("classes2.dex", b"c" * 30),
    ("lib/arm64-v8a/libzstd.so", b"l" * 80),
    ("lib/x86_64/libzstd.so", b"l" * 70),
    ("res/layout/main.xml", b"x" * 20),
    ("resources.arsc", b"a" * 40),
    ("AndroidManifest.xml", b"m" * 10),
    ("META-INF/MANIFEST.MF", b"s" * 5),
    ("kotlin/other.bin", b"o" * 3),
)

#: Every fixture entry is stored, so these are both its stored and its uncompressed bytes.
PAYLOAD_BYTES = sum(len(data) for _, data in ENTRIES)


def write_apk(directory: pathlib.Path) -> pathlib.Path:
    """An APK-shaped zip whose entries are the table above; stored, so sizes are exact."""
    path = directory / "fixture.apk"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as archive:
        for name, data in ENTRIES:
            archive.writestr(name, data)
    return path


class GroupTest(unittest.TestCase):
    def test_each_apk_group_is_named_and_summed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        groups = {group.name: group for group in payload.groups()}
        self.assertEqual(
            ("assets", 3, 1150, 1150),
            (
                groups["assets"].name,
                groups["assets"].entries,
                groups["assets"].stored_bytes,
                groups["assets"].uncompressed_bytes,
            ),
        )
        self.assertEqual((2, 230), (groups["dex"].entries, groups["dex"].stored_bytes))
        self.assertEqual(80, groups["lib/arm64-v8a"].stored_bytes)
        self.assertEqual(60, groups["res"].stored_bytes)

    def test_the_payload_is_every_entry_added(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        self.assertEqual(PAYLOAD_BYTES, payload.payload_bytes)
        self.assertGreater(payload.apk_bytes, payload.payload_bytes)

    def test_groups_are_ordered_by_stored_bytes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        self.assertEqual(
            ["assets", "dex", "lib/arm64-v8a", "lib/x86_64", "res", "manifest", "META-INF", "other"],
            [group.name for group in payload.groups()],
        )

    def test_the_largest_entries_are_the_first_by_stored_bytes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        self.assertEqual(
            ["assets/spaces/base/rootfs-arm64-v8a.tzst", "classes.dex", "assets/space-tools/docker.py"],
            [entry.name for entry in payload.largest(3)],
        )

    def test_classes_and_resources_share_the_groups_an_apk_reader_names(self) -> None:
        self.assertEqual("dex", group_of("classes10.dex"))
        self.assertEqual("dex", group_of("classes.dex"))
        self.assertEqual("res", group_of("resources.arsc"))
        self.assertEqual("res", group_of("res/layout/main.xml"))
        self.assertEqual("manifest", group_of("AndroidManifest.xml"))
        self.assertEqual("META-INF", group_of("META-INF/MANIFEST.MF"))
        self.assertEqual("lib/x86_64", group_of("lib/x86_64/libzstd.so"))
        self.assertEqual("other", group_of("kotlin/other.bin"))


class PrefixTest(unittest.TestCase):
    def test_a_prefix_lists_the_entries_beneath_it(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
            text = prefix_report(payload, "assets/space-tools/")
        self.assertIn("assets/space-tools/docker.py", text)
        self.assertIn("assets/space-tools/docker_test.py", text)
        self.assertNotIn("rootfs-arm64-v8a.tzst", text)
        self.assertIn("2 entries", text)

    def test_a_prefix_that_matches_nothing_names_itself(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        with self.assertRaises(ValueError) as caught:
            prefix_report(payload, "assets/space-tools/__pycache__/")
        self.assertIn("assets/space-tools/__pycache__/", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_the_report_prints_the_groups_their_share_and_the_total(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp)))
        text = report(payload)
        self.assertIn("assets", text)
        self.assertIn("1150", text)
        self.assertIn("71.5%", text)
        self.assertIn(str(PAYLOAD_BYTES), text)

    def test_a_file_that_is_not_an_apk_names_the_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "not-an-apk.zip"
            path.write_bytes(b"not a zip")
        with self.assertRaises(ValueError) as caught:
            read_apk(path)
        self.assertIn(str(path), str(caught.exception))
        self.assertIn("APK", str(caught.exception))

    def test_an_apk_with_no_entries_names_the_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "empty.apk"
            with zipfile.ZipFile(path, "w"):
                pass
        with self.assertRaises(ValueError) as caught:
            read_apk(path)
        self.assertIn(str(path), str(caught.exception))


class MainTest(unittest.TestCase):
    def test_the_cli_prints_the_group_table_for_one_apk(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp))
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(0, main([str(apk)]))
        self.assertIn("assets", output.getvalue())
        self.assertIn(str(PAYLOAD_BYTES), output.getvalue())

    def test_the_cli_prefix_lists_one_subtree(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp))
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(0, main([str(apk), "--prefix", "assets/space-tools/"]))
        self.assertIn("docker_test.py", output.getvalue())
        self.assertNotIn("rootfs-arm64-v8a.tzst", output.getvalue())


if __name__ == "__main__":
    unittest.main()
