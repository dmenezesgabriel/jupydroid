#!/usr/bin/env python3
"""Pins `read_rootfs_payload.py` on a tzst fixture built from known members."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tarfile
import tempfile
import unittest
from compression import zstd

from read_rootfs_payload import main, read_rootfs, rootfs_report

MEMBERS: tuple[tuple[str, bytes], ...] = (
    ("usr/bin/python3.12", b"p" * 300),
    ("usr/lib/python3.12/site-packages/numpy/core.so", b"n" * 500),
    ("usr/lib/python3.12/site-packages/pip/_internal.py", b"i" * 100),
    ("usr/share/doc/readme", b"d" * 40),
    ("home/jupydroid/notebook.ipynb", b"w" * 25),
    ("etc/passwd", b"e" * 10),
    ("top-level-file", b"t" * 7),
)

UNCOMPRESSED_BYTES = sum(len(data) for _, data in MEMBERS)


def write_tzst(directory: pathlib.Path) -> pathlib.Path:
    """A zstd-compressed tar carrying the fixture files, a directory and a symlink."""
    payload = io.BytesIO()
    with tarfile.open(fileobj=payload, mode="w") as archive:
        folder = tarfile.TarInfo("usr/lib")
        folder.type = tarfile.DIRTYPE
        archive.addfile(folder)
        link = tarfile.TarInfo("usr/bin/python")
        link.type = tarfile.SYMTYPE
        link.linkname = "python3.12"
        archive.addfile(link)
        for name, data in MEMBERS:
            info = tarfile.TarInfo(name)
            info.size = len(data)
            archive.addfile(info, io.BytesIO(data))
    path = directory / "rootfs-arm64-v8a.tzst"
    path.write_bytes(zstd.compress(payload.getvalue()))
    return path


class ReadTest(unittest.TestCase):
    def test_every_regular_member_is_read_and_directories_and_links_are_skipped(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = write_tzst(pathlib.Path(tmp))
            compressed = path.stat().st_size
            payload = read_rootfs(path)
        self.assertEqual(7, len(payload.members))
        self.assertEqual(UNCOMPRESSED_BYTES, payload.uncompressed_bytes)
        self.assertEqual(compressed, payload.compressed_bytes)

    def test_the_two_byte_depths_name_the_groups_a_tree_asks_for(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        two = {group.name: (group.files, group.bytes) for group in payload.groups(depth=2)}
        self.assertEqual((2, 600), two["usr/lib"])
        self.assertEqual((1, 300), two["usr/bin"])
        self.assertEqual((1, 40), two["usr/share"])
        self.assertEqual((1, 25), two["home/jupydroid"])
        self.assertEqual((1, 10), two["etc"])
        self.assertEqual((1, 7), two["."])

    def test_a_deeper_depth_splits_the_same_members_further(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        three = {group.name: (group.files, group.bytes) for group in payload.groups(depth=3)}
        self.assertEqual((2, 600), three["usr/lib/python3.12"])
        self.assertEqual((1, 300), three["usr/bin"])
        self.assertEqual((1, 40), three["usr/share/doc"])

    def test_a_prefix_groups_only_what_is_beneath_it(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        site = payload.groups(depth=1, prefix="usr/lib/python3.12/site-packages")
        self.assertEqual(
            [
                ("usr/lib/python3.12/site-packages/numpy", 1, 500),
                ("usr/lib/python3.12/site-packages/pip", 1, 100),
            ],
            [(group.name, group.files, group.bytes) for group in site],
        )

    def test_a_prefix_matches_path_components_not_a_string(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        self.assertEqual([], list(payload.groups(depth=1, prefix="usr/libz")))

    def test_the_largest_members_are_the_first_by_bytes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        self.assertEqual(
            [
                "usr/lib/python3.12/site-packages/numpy/core.so",
                "usr/bin/python3.12",
                "usr/lib/python3.12/site-packages/pip/_internal.py",
            ],
            [member.path for member in payload.largest(3)],
        )

    def test_a_prefix_limits_the_largest_members_too(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        self.assertEqual(
            [
                "usr/lib/python3.12/site-packages/numpy/core.so",
                "usr/lib/python3.12/site-packages/pip/_internal.py",
            ],
            [member.path for member in payload.largest(3, prefix="usr/lib/python3.12/site-packages")],
        )


class ReportTest(unittest.TestCase):
    def test_the_report_prints_the_compressed_and_uncompressed_totals_and_the_groups(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        text = rootfs_report(payload)
        self.assertIn(str(UNCOMPRESSED_BYTES), text)
        self.assertIn("usr/lib", text)
        self.assertIn("61.1%", text)

    def test_a_prefix_with_no_members_names_itself(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_rootfs(write_tzst(pathlib.Path(tmp)))
        with self.assertRaises(ValueError) as caught:
            rootfs_report(payload, prefix="usr/share/missing")
        self.assertIn("usr/share/missing", str(caught.exception))

    def test_a_file_that_is_not_a_tzst_names_the_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "not-a-rootfs.tzst"
            path.write_bytes(b"not a zstd tar")
        with self.assertRaises(ValueError) as caught:
            read_rootfs(path)
        self.assertIn(str(path), str(caught.exception))
        self.assertIn("tzst", str(caught.exception).lower())


class MainTest(unittest.TestCase):
    def test_the_cli_prints_a_depth_and_prefix_reading(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = write_tzst(pathlib.Path(tmp))
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(
                    0,
                    main([str(path), "--depth", "1", "--prefix", "usr/lib/python3.12/site-packages"]),
                )
        self.assertIn("site-packages/numpy", output.getvalue())
        self.assertNotIn("usr/bin/python3.12", output.getvalue())


if __name__ == "__main__":
    unittest.main()
