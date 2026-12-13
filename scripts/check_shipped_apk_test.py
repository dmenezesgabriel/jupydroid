#!/usr/bin/env python3
"""Pins `check_shipped_apk.py`'s verdict on synthetic APKs: what it accepts, and what it names."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest
import zipfile

from check_shipped_apk import (
    BASELINE_PROFILE,
    BASELINE_PROFILE_FLOOR_BYTES,
    BASELINE_PROFILE_METADATA,
    baseline_profile_problems,
    dex_over_ceiling_problems,
    main,
    native_library_groups,
    report,
    resources_over_ceiling_problems,
    shipped_apk_problems,
    space_payload_problems,
)
from read_apk_payload import ApkPayload, PayloadEntry, read_apk

#: An APK that carries a Space's own pair: one image, one glibc overlay, on the only ABI the
#: platform ever loads, and a compiled profile heavy enough to be the app's own capture.
CAPTURED_BASELINE_PROFILE = BASELINE_PROFILE_FLOOR_BYTES + 1000
ARM64_ONLY: tuple[tuple[str, bytes], ...] = (
    ("assets/spaces/base/rootfs-arm64-v8a.tzst", b"r" * 1000),
    ("assets/spaces/gnu/gnu-arm64-v8a.tzst", b"g" * 400),
    (BASELINE_PROFILE, b"p" * CAPTURED_BASELINE_PROFILE),
    (BASELINE_PROFILE_METADATA, b"m" * 200),
    ("classes.dex", b"c" * 200),
    ("lib/arm64-v8a/libproot.so", b"p" * 80),
    ("lib/arm64-v8a/libproot-loader.so", b"l" * 40),
)


def payload_of(sizes: tuple[tuple[str, int], ...]) -> ApkPayload:
    """One APK's payload as its zip table would report it, at sizes no fixture writes to disk.

    ```
    payload_of((("classes.dex", 54_626_916),)).groups()[0].name  # -> "dex"
    ```
    """
    entries = tuple(PayloadEntry(name, size, size) for name, size in sizes)
    return ApkPayload(path=pathlib.Path("fixture.apk"), apk_bytes=sum(size for _, size in sizes), entries=entries)


def write_apk(directory: pathlib.Path, entries: tuple[tuple[str, bytes], ...]) -> pathlib.Path:
    """An APK-shaped zip holding `entries`; stored, so the table's sizes are the bytes."""
    path = directory / "fixture.apk"
    with zipfile.ZipFile(path, "w", zipfile.ZIP_STORED) as archive:
        for name, data in entries:
            archive.writestr(name, data)
    return path


class CompiledProfileTest(unittest.TestCase):
    """The profile AGP compiles from the libraries' rules and `app/src/main/baseline-prof.txt`."""

    def test_an_apk_without_the_compiled_profile_is_refused(self) -> None:
        entries = tuple(entry for entry in ARM64_ONLY if not entry[0].startswith(BASELINE_PROFILE))
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = baseline_profile_problems(payload)
        self.assertEqual(2, len(problems))
        self.assertIn(BASELINE_PROFILE, problems[0])
        self.assertIn(BASELINE_PROFILE_METADATA, problems[1])

    def test_a_profile_of_the_libraries_alone_is_named_with_its_size(self) -> None:
        entries = tuple((name, b"p" * 9_231) if name == BASELINE_PROFILE else (name, data) for name, data in ARM64_ONLY)
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = baseline_profile_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("9,231", problems[0])
        self.assertIn(f"{BASELINE_PROFILE_FLOOR_BYTES:,}", problems[0])

    def test_a_captured_profile_beside_its_metadata_passes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), ARM64_ONLY))
        self.assertEqual([], baseline_profile_problems(payload))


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


class DexCeilingTest(unittest.TestCase):
    def test_a_dex_group_over_its_ceiling_is_named_with_its_size_and_the_ceiling(self) -> None:
        payload = payload_of(
            (
                ("classes.dex", 31_796_092),
                ("classes2.dex", 10_366_708),
                ("classes3.dex", 11_221_716),
                ("classes4.dex", 1_242_400),
                ("lib/arm64-v8a/libproot.so", 80),
            ),
        )
        problems = dex_over_ceiling_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("54,626,916", problems[0])
        self.assertIn("20,000,000", problems[0])
        self.assertIn("dex", problems[0])

    def test_a_dex_group_inside_its_ceiling_is_accepted(self) -> None:
        payload = payload_of((("classes.dex", 12_000_000), ("lib/arm64-v8a/libproot.so", 80)))
        self.assertEqual([], dex_over_ceiling_problems(payload))

    def test_an_apk_with_no_dex_at_all_is_a_problem(self) -> None:
        payload = payload_of((("lib/arm64-v8a/libproot.so", 80),))
        problems = dex_over_ceiling_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("classes.dex", problems[0])

    def test_the_dex_ceiling_counts_every_dex_file_of_the_group(self) -> None:
        payload = payload_of(
            (("classes.dex", 25_000_000), ("classes2.dex", 16_000_000), ("lib/arm64-v8a/libproot.so", 80)),
        )
        problems = dex_over_ceiling_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("41,000,000", problems[0])


class ResourceCeilingTest(unittest.TestCase):
    def test_resources_over_their_ceiling_are_named_with_their_size_and_the_ceiling(self) -> None:
        payload = payload_of(
            (
                ("classes.dex", 200),
                ("res/values/strings.xml", 700_000),
                ("resources.arsc", 300_000),
                ("lib/arm64-v8a/libproot.so", 80),
            ),
        )
        problems = resources_over_ceiling_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("1,000,000", problems[0])
        self.assertIn("700,000", problems[0])
        self.assertIn("res", problems[0])

    def test_resources_inside_their_ceiling_are_accepted(self) -> None:
        payload = payload_of(
            (("classes.dex", 200), ("res/values/strings.xml", 400_000), ("lib/arm64-v8a/libproot.so", 80)),
        )
        self.assertEqual([], resources_over_ceiling_problems(payload))


class SpacePayloadTest(unittest.TestCase):
    """A Space gains one image and one glibc overlay on its first start; the release carries those."""

    def test_an_apk_carrying_the_image_and_the_overlay_is_accepted(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), ARM64_ONLY))
        self.assertEqual([], space_payload_problems(payload))

    def test_a_third_payload_beside_them_is_named(self) -> None:
        entries = ARM64_ONLY + (("assets/spaces/base/rootfs-x86_64.tzst", b"r" * 300),)
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = space_payload_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("assets/spaces/base/rootfs-x86_64.tzst", problems[0])
        self.assertIn("assets/spaces/gnu/gnu-arm64-v8a.tzst", problems[0])

    def test_a_missing_overlay_is_named_with_the_path_it_should_be_at(self) -> None:
        entries = tuple(entry for entry in ARM64_ONLY if not entry[0].startswith("assets/spaces/gnu/"))
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = space_payload_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("assets/spaces/gnu/gnu-arm64-v8a.tzst", problems[0])

    def test_a_missing_image_is_named_with_the_path_it_should_be_at(self) -> None:
        entries = tuple(entry for entry in ARM64_ONLY if not entry[0].startswith("assets/spaces/base/"))
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), entries))
        problems = space_payload_problems(payload)
        self.assertEqual(1, len(problems))
        self.assertIn("assets/spaces/base/rootfs-arm64-v8a.tzst", problems[0])


class ReportTest(unittest.TestCase):
    def test_the_report_states_the_dex_and_resource_totals_against_their_ceilings(self) -> None:
        payload = payload_of((("classes.dex", 200), ("lib/arm64-v8a/libproot.so", 80)))
        text = report(payload, [])
        self.assertIn("dex: 200 B", text)
        self.assertIn("20,000,000", text)
        self.assertIn("700,000", text)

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

    def test_the_report_names_the_payloads_a_space_gains(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            payload = read_apk(write_apk(pathlib.Path(tmp), ARM64_ONLY))
        text = report(payload, [])
        self.assertIn("assets/spaces/base/rootfs-arm64-v8a.tzst", text)
        self.assertIn("assets/spaces/gnu/gnu-arm64-v8a.tzst", text)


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

    def test_the_cli_exits_one_on_an_apk_whose_resources_exceed_their_ceiling(self) -> None:
        entries = ARM64_ONLY + (("res/values/strings.xml", b"s" * 850_000),)
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp), entries)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(1, main([str(apk)]))
        self.assertIn("res", output.getvalue())

    def test_the_cli_exits_one_on_a_third_payload_beside_the_pair(self) -> None:
        entries = ARM64_ONLY + (("assets/spaces/base/rootfs-x86_64.tzst", b"r" * 300),)
        with tempfile.TemporaryDirectory() as tmp:
            apk = write_apk(pathlib.Path(tmp), entries)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(1, main([str(apk)]))
        self.assertIn("assets/spaces/base/rootfs-x86_64.tzst", output.getvalue())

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
