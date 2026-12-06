#!/usr/bin/env python3
"""Pins `check_shipped_apk.py`'s verdict on synthetic APKs: what it accepts, and what it names."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest
import zipfile

from check_shipped_apk import main, native_library_groups, report, shipped_apk_problems
from read_apk_payload import read_apk

#: An APK that carries a Space's own pair: the only ABI the platform ever loads.
ARM64_ONLY: tuple[tuple[str, bytes], ...] = (
    ("assets/spaces/base/rootfs-arm64-v8a.tzst", b"r" * 1000),
    ("classes.dex", b"c" * 200),
    ("lib/arm64-v8a/libproot.so", b"p" * 80),
    ("lib/arm64-v8a/libproot-loader.so", b"l" * 40),
)


def write_apk(directory: pathlib.Path, entries: tuple[tuple[str, bytes], ...]) -> pathlib.Path:
    """An APK-shaped zip holding `entries`; stored, so the table's sizes are the bytes."""
    path = directory / "fixture.apk"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as archive:
        for name, data in entries:
            archive.writestr(name, data)
    return path


class VerdictTest(unittest.TestCase):
    def test_an_apk_that_carries_arm64_alone_has_no_problems(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), ARM64_ONLY))
        self.assertEqual([], shipped_apk_problems(payload))

    def test_every_other_abi_group_is_named_with_the_files_it_carries(self) -> None:
        entries = ARM64_ONLY + (
            ("lib/x86_64/libzstd-jni-1.5.7-24.so", b"z" * 30),
            ("lib/x86_64/libandroidx.graphics.path.so", b"g" * 10),
            ("lib/armeabi-v7a/libzstd-jni-1.5.7-24.so", b"z" * 20),
        )
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = shipped_apk_problems(payload)
        self.assertEqual(2, len(problems))
        joined = "\n".join(problems)
        self.assertIn("lib/x86_64", joined)
        self.assertIn("lib/x86_64/libzstd-jni-1.5.7-24.so", joined)
        self.assertIn("lib/armeabi-v7a", joined)
        self.assertNotIn("lib/arm64-v8a ships", joined)

    def test_an_apk_with_no_native_libraries_is_a_problem(self) -> None:
        entries = tuple(entry for entry in ARM64_ONLY if not entry[0].startswith("lib/"))
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = shipped_apk_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("lib/arm64-v8a", problems[0])

    def test_a_library_stored_outside_an_abi_group_is_a_problem(self) -> None:
        entries = ARM64_ONLY + (("lib/libfoo.so", b"f" * 10),)
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = shipped_apk_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("lib/libfoo.so", problems[0])

    def test_the_groups_read_are_the_library_groups_alone(self) -> None:
        entries = ARM64_ONLY + (("lib/x86/libzstd-jni-1.5.7-24.so", b"z" * 30),)
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        self.assertEqual(["lib/arm64-v8a", "lib/x86"], [group.name for group in native_library_groups(payload)])


class ReportTest(unittest.TestCase):
    def test_a_clean_apk_says_what_it_read(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), ARM64_ONLY))
        text = report(payload, [])
        self.assertIn(str(payload.apk_bytes), text)
        self.assertIn("lib/arm64-v8a", text)
        self.assertIn("ok", text)

    def test_a_problem_comes_with_the_groups_and_the_verdict(self) -> None:
        entries = ARM64_ONLY + (("lib/x86/libzstd-jni-1.5.7-24.so", b"z" * 30),)
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        text = report(payload, shipped_apk_problems(payload))
        self.assertIn("lib/x86", text)
        self.assertNotIn("ok:", text)


class MainTest(unittest.TestCase):
    def test_the_cli_exits_zero_on_an_apk_that_carries_arm64_alone(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp), ARM64_ONLY)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(0, main([str(apk)]))
        self.assertIn("ok", output.getvalue())

    def test_the_cli_exits_one_and_names_the_group_that_does_not_belong(self) -> None:
        entries = ARM64_ONLY + (("lib/x86/libzstd-jni-1.5.7-24.so", b"z" * 30),)
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp), entries)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(1, main([str(apk)]))
        self.assertIn("lib/x86", output.getvalue())

    def test_the_cli_names_a_file_that_is_not_an_apk(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "not-an-apk.zip"
            path.write_bytes(b"not a zip")
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(1, main([str(path)]))
        self.assertIn(str(path), output.getvalue())


if __name__ == "__main__":
    unittest.main()
