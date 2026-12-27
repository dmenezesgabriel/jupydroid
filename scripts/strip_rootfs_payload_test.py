#!/usr/bin/env python3
"""Pins `strip_rootfs_payload.py` on synthetic blobs: what it drops, what it keeps, what it strips."""

from __future__ import annotations

import contextlib
import io
import pathlib
import struct
import tarfile
import tempfile
import unittest
from compression import zstd

from strip_rootfs_payload import StripReport, drop_reason, main, report_text, strip_payload

ELF64_AARCH64_MACHINE = 183

#: The material a Space never loads, one member per class.
DROPPED: tuple[tuple[str, bytes], ...] = (
    ("usr/lib/python3.12/site-packages/debugpy/_vendored/pydevd/attach/attach_x86.pdb", b"d" * 400),
    ("usr/lib/python3.12/site-packages/nbdime/webapp/static/nbdime.js.map", b"m" * 300),
    ("usr/lib/python3.12/site-packages/debugpy/_vendored/pydevd/pydevd_cython.c", b"c" * 200),
    ("usr/lib/python3.12/site-packages/debugpy/_vendored/pydevd/windows/attach.cpp", b"p" * 100),
)

#: What a compiling `pip install`, a type checker and a link step still need.
KEPT: tuple[tuple[str, bytes], ...] = (
    ("usr/include/python3.12/Python.h", b"h" * 120),
    ("usr/lib/python3.12/site-packages/numpy/_core/include/numpy/ndarraytypes.h", b"n" * 90),
    ("usr/lib/python3.12/site-packages/scipy/linalg/cython_lapack.pxd", b"x" * 80),
    ("usr/lib/python3.12/site-packages/numpy/_core/lib/libnpymath.a", b"a" * 70),
    ("usr/lib/python3.12/site-packages/pip/_internal/models/scheme.pyi", b"s" * 60),
    ("usr/lib/python3.12/site-packages/pip/_internal/models/__pycache__/scheme.cpython-312.pyc", b"y" * 50),
)

ELF_MEMBER = "usr/lib/python3.12/site-packages/scipy/linalg/_flapack.cpython-312-aarch64-linux-musl.so"
LINKER_SCRIPT_MEMBER = "usr/lib/python3.12/site-packages/pkg/linker.so"


def aarch64_elf(size: int = 128) -> bytes:
    """An ELF64 header for aarch64 and nothing else: what the filter reads before it calls `strip`."""
    header = bytearray(size)
    header[:4] = b"\x7fELF"
    header[4] = 2
    header[5] = 1
    header[6] = 1
    struct.pack_into("<H", header, 0x12, ELF64_AARCH64_MACHINE)
    return bytes(header)


def write_tzst(directory: pathlib.Path, members: tuple[tuple[str, bytes], ...]) -> pathlib.Path:
    """A zstd-compressed tar holding `members`, the shape `docker export | zstd` writes."""
    payload = io.BytesIO()
    with tarfile.open(fileobj=payload, mode="w", format=tarfile.PAX_FORMAT) as archive:
        for name, data in members:
            info = tarfile.TarInfo(name)
            info.size = len(data)
            archive.addfile(info, io.BytesIO(data))
    path = directory / "rootfs-arm64-v8a.tzst"
    path.write_bytes(zstd.compress(payload.getvalue()))
    return path


def members_of(path: pathlib.Path) -> dict[str, bytes]:
    """Every regular member of the tzst at `path`, read back through the tool that wrote it."""
    with tarfile.open(path, "r:zst") as archive:
        return {member.name: archive.extractfile(member).read() for member in archive if member.isfile()}


def entries_of(path: pathlib.Path) -> tuple[tuple[str, int, int, bytes, str], ...]:
    """Every member's name, mode, mtime, type and link target: what an extractor sees besides bytes."""
    with tarfile.open(path, "r:zst") as archive:
        return tuple((member.name, member.mode, member.mtime, member.type, member.linkname) for member in archive)


def write_linked_tzst(directory: pathlib.Path) -> pathlib.Path:
    """A tzst carrying an executable, a symlink and a hard link: the shapes a rewrite can lose."""
    payload = io.BytesIO()
    with tarfile.open(fileobj=payload, mode="w", format=tarfile.PAX_FORMAT) as archive:
        executable = tarfile.TarInfo("usr/bin/python3.12")
        executable.size = len(b"#!/bin/sh\n")
        executable.mode = 0o755
        executable.mtime = 1_700_000_000
        archive.addfile(executable, io.BytesIO(b"#!/bin/sh\n"))
        link = tarfile.TarInfo("usr/bin/python")
        link.type = tarfile.SYMTYPE
        link.linkname = "python3.12"
        link.mtime = 1_700_000_001
        archive.addfile(link)
        plain = tarfile.TarInfo("usr/share/plain")
        plain.size = len(b"t\n")
        plain.mode = 0o600
        plain.mtime = 1_700_000_002
        archive.addfile(plain, io.BytesIO(b"t\n"))
        hard = tarfile.TarInfo("usr/share/hard")
        hard.type = tarfile.LNKTYPE
        hard.linkname = "usr/share/plain"
        archive.addfile(hard)
    path = directory / "rootfs-arm64-v8a.tzst"
    path.write_bytes(zstd.compress(payload.getvalue()))
    return path


def write_fake_strip(directory: pathlib.Path) -> tuple[pathlib.Path, pathlib.Path]:
    """A stand-in for binutils that records its arguments and replaces each file's bytes."""
    log = directory / "strip-calls.txt"
    script = directory / "fake-strip.sh"
    script.write_text(
        f'#!/bin/sh\necho "$@" >> "{log}"\nfor file in "$@"; do\n  [ -f "$file" ] && printf stripped > "$file"\ndone\n',
    )
    script.chmod(0o755)
    return script, log


class StripTest(unittest.TestCase):
    def test_it_dropsDebugSymbolsSourceMapsAndCompiledSources(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), DROPPED + KEPT)
            output = pathlib.Path(tmp) / "stripped.tzst"
            strip_payload(source, output, strip_command=("true",))
            kept = members_of(output)
        for name, _ in DROPPED:
            self.assertNotIn(name, kept)
        for name, _ in KEPT:
            self.assertIn(name, kept)

    def test_itDropsTheGnuPayloadsUnusedLibpythonAndKeepsTheMuslImages(self) -> None:
        members = KEPT + (
            ("opt/gnu/python/lib/libpython3.12.so.1.0", b"e" * 500),
            ("opt/gnu/python/lib/libpython3.so", b"s" * 60),
            ("usr/lib/libpython3.12.so.1.0", b"m" * 500),
        )
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), members)
            output = pathlib.Path(tmp) / "stripped.tzst"
            report = strip_payload(source, output, strip_command=("true",))
            kept = members_of(output)
            text = report_text(report)
        self.assertNotIn("opt/gnu/python/lib/libpython3.12.so.1.0", kept)
        self.assertNotIn("opt/gnu/python/lib/libpython3.so", kept)
        self.assertIn("usr/lib/libpython3.12.so.1.0", kept)
        self.assertIn("unused libpython", text)
        self.assertIn("libpython", text)

    def test_itKeepsTheHeadersStubsStaticLibrariesAndBytecodeUntouched(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), KEPT)
            output = pathlib.Path(tmp) / "stripped.tzst"
            strip_payload(source, output, strip_command=("true",))
            kept = members_of(output)
        for name, data in KEPT:
            self.assertEqual(data, kept[name])

    def test_itHandsAnAarch64ElfToTheStripCommandItIsGiven(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), ((ELF_MEMBER, aarch64_elf()),))
            script, log = write_fake_strip(pathlib.Path(tmp))
            output = pathlib.Path(tmp) / "stripped.tzst"
            report = strip_payload(source, output, strip_command=(str(script),))
            kept = members_of(output)
            calls = log.read_text() if log.exists() else ""
        self.assertEqual(b"stripped", kept[ELF_MEMBER])
        self.assertEqual(1, report.stripped_members)
        self.assertEqual(1, len(calls.splitlines()))
        self.assertIn("--strip-unneeded", calls)

    def test_itLeavesAFileThatIsNotAnElfAlone(self) -> None:
        linker_script = b"GROUP ( libc.so.6 )\n"
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), ((LINKER_SCRIPT_MEMBER, linker_script),))
            script, log = write_fake_strip(pathlib.Path(tmp))
            output = pathlib.Path(tmp) / "stripped.tzst"
            report = strip_payload(source, output, strip_command=(str(script),))
            kept = members_of(output)
            called = log.exists()
        self.assertEqual(linker_script, kept[LINKER_SCRIPT_MEMBER])
        self.assertEqual(0, report.stripped_members)
        self.assertFalse(called)

    def test_itPreservesModesTimesAndLinks(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_linked_tzst(pathlib.Path(tmp))
            output = pathlib.Path(tmp) / "stripped.tzst"
            strip_payload(source, output, strip_command=("true",))
            before = entries_of(source)
            after = entries_of(output)
        self.assertEqual(before, after)

    def test_itRefusesAFileThatIsNotATzst(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = pathlib.Path(tmp) / "not-a-rootfs.tzst"
            source.write_bytes(b"not a zstd tar")
            with self.assertRaises(ValueError) as caught:
                strip_payload(source, pathlib.Path(tmp) / "out.tzst", strip_command=("true",))
        self.assertIn(str(source), str(caught.exception))
        self.assertIn("tzst", str(caught.exception).lower())

    def test_theReportNamesEachClassAndTheBytesItRemoved(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), DROPPED + KEPT)
            output = pathlib.Path(tmp) / "stripped.tzst"
            report = strip_payload(source, output, strip_command=("true",))
            text = report_text(report)
        self.assertIsInstance(report, StripReport)
        self.assertLess(report.after_bytes, report.before_bytes)
        self.assertIn(".pdb", text)
        self.assertIn("debug symbols", text)
        self.assertIn(".map", text)
        self.assertIn("source maps", text)
        self.assertIn("vendored sources", text)
        self.assertIn(f"{report.before_bytes:,} B", text)
        self.assertIn(f"{report.after_bytes:,} B", text)

    def test_aSecondRunDropsNothingAndKeepsTheSameMembers(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), DROPPED + KEPT)
            first = pathlib.Path(tmp) / "first.tzst"
            second = pathlib.Path(tmp) / "second.tzst"
            strip_payload(source, first, strip_command=("true",))
            again = strip_payload(first, second, strip_command=("true",))
            names = sorted(members_of(first))
            self.assertEqual(names, sorted(members_of(second)))
        self.assertEqual((), again.removed)

    def test_itRewritesTheBlobInPlaceLikeTheBuildScriptsDo(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), DROPPED + KEPT)
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                status = main([str(source), "--strip", "true"])
            kept = members_of(source)
            self.assertEqual(0, status)
        self.assertEqual(sorted(name for name, _ in KEPT), sorted(kept))
        self.assertIn("dropped:", printed.getvalue())
        self.assertFalse((source.parent / f"{source.name}.tmp").exists())

    def test_mainWritesTheOutputAndExitsZero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            source = write_tzst(pathlib.Path(tmp), DROPPED + KEPT)
            output = pathlib.Path(tmp) / "stripped.tzst"
            printed = io.StringIO()
            with contextlib.redirect_stdout(printed):
                status = main([str(source), "--output", str(output), "--strip", "true"])
            self.assertEqual(0, status)
            self.assertTrue(output.is_file())
        self.assertIn("dropped:", printed.getvalue())


class DropReasonTest(unittest.TestCase):
    def test_theThreeClassesAreNamedByTheirSuffix(self) -> None:
        self.assertEqual("debug symbols", drop_reason("a/b/attach_amd64.pdb"))
        self.assertEqual("source maps", drop_reason("a/b/nbdime.js.map"))
        self.assertEqual("vendored sources", drop_reason("a/b/pydevd_cython.c"))
        self.assertEqual("vendored sources", drop_reason("a/b/windows/attach.cpp"))

    def test_aHeaderAStubAnArchiveOrBytecodeIsKept(self) -> None:
        for name in ("Python.h", "numpy/ndarraytypes.h", "cython_lapack.pxd", "libnpymath.a", "scheme.pyi", "x.pyc"):
            self.assertIsNone(drop_reason(f"usr/lib/python3.12/site-packages/pkg/{name}"))

    def test_theSuffixIsCaseInsensitive(self) -> None:
        self.assertEqual("source maps", drop_reason("a/b/MAIN.MAP"))

    def test_theGnuPayloadsLibpythonSharedLibrariesAreDroppedButTheMuslOnesKept(self) -> None:
        self.assertEqual("unused libpython", drop_reason("opt/gnu/python/lib/libpython3.12.so.1.0"))
        self.assertEqual("unused libpython", drop_reason("opt/gnu/python/lib/libpython3.12.so"))
        self.assertEqual("unused libpython", drop_reason("opt/gnu/python/lib/libpython3.so"))
        self.assertIsNone(drop_reason("usr/lib/libpython3.12.so.1.0"))
        self.assertIsNone(drop_reason("opt/gnu/python/lib/python3.12/site-packages/x.py"))
        self.assertIsNone(drop_reason("opt/gnu/python/lib/libpython3.12.a"))


if __name__ == "__main__":
    unittest.main()
