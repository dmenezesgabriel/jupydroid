#!/usr/bin/env python3
"""Pins `check_rootfs_payload.py` on synthetic rootfs blobs: what it refuses, and what it names."""

from __future__ import annotations

import contextlib
import dataclasses
import io
import pathlib
import struct
import tarfile
import tempfile
import unittest
from compression import zstd

from check_rootfs_payload import main, read_containment, read_payload, report_text

ELF64_AARCH64_MACHINE = 183
X86_64_MACHINE = 62

#: What a released payload still carries: headers, stubs, an archive, bytecode, and an ELF.
CLEAN: tuple[tuple[str, bytes], ...] = (
    ("usr/include/python3.12/Python.h", b"h" * 120),
    ("usr/lib/python3.12/site-packages/numpy/_core/include/numpy/ndarraytypes.h", b"n" * 90),
    ("usr/lib/python3.12/site-packages/numpy/_core/lib/libnpymath.a", b"a" * 70),
    ("usr/lib/python3.12/site-packages/pip/_internal/models/scheme.pyi", b"s" * 60),
    ("usr/lib/python3.12/site-packages/pip/_internal/models/__pycache__/scheme.cpython-312.pyc", b"y" * 50),
)


def elf_with_sections(sections: tuple[str, ...], machine: int = ELF64_AARCH64_MACHINE) -> bytes:
    """An ELF64 for [machine] whose section table names [sections], plus `.shstrtab` and `.text`."""
    labels = (".shstrtab", *sections, ".text")
    offsets: dict[str, int] = {}
    names = b"\0"
    for label in labels:
        offsets[label] = len(names)
        names += label.encode() + b"\0"
    content = b""
    bodies: dict[str, tuple[int, int]] = {}
    for label in sections:
        bodies[label] = (64 + len(content), 4)
        content += b"\0" * 4
    bodies[".shstrtab"] = (64 + len(content), len(names))
    content += names
    bodies[".text"] = (64, 4)
    section_offset = 64 + len(content)
    count = len(labels) + 1
    identifiers = bytearray(64)
    identifiers[:4] = b"\x7fELF"
    identifiers[4] = 2
    identifiers[5] = 1
    identifiers[6] = 1
    struct.pack_into("<H", identifiers, 0x12, machine)
    struct.pack_into("<Q", identifiers, 0x28, section_offset)
    struct.pack_into("<HHH", identifiers, 0x3A, 64, count, 1)
    table = bytearray(64 * count)
    for index, label in enumerate(labels, start=1):
        section_type = 3 if label == ".shstrtab" else 1
        offset, size = bodies[label]
        struct.pack_into(
            "<IIQQQQIIQQ",
            table,
            index * 64,
            offsets[label],
            section_type,
            0,
            0,
            offset,
            size,
            0,
            0,
            1,
            0,
        )
    return bytes(identifiers) + content + bytes(table)


def write_tzst(directory: pathlib.Path, members: tuple[tuple[str, bytes], ...]) -> pathlib.Path:
    """A zstd-compressed tar holding `members`, the shape `docker export | zstd` writes."""
    return write_payload(directory, tuple(Entry(name, data) for name, data in members))


@dataclasses.dataclass(frozen=True)
class Entry:
    """One member of a synthetic payload: a file with `data`, a directory, or a symlink to `link`."""

    name: str
    data: bytes = b""
    link: str | None = None
    directory: bool = False

    def tarinfo(self) -> tarfile.TarInfo:
        info = tarfile.TarInfo(f"{self.name}/" if self.directory else self.name)
        if self.link is not None:
            info.type = tarfile.SYMTYPE
            info.linkname = self.link
        elif self.directory:
            info.type = tarfile.DIRTYPE
        else:
            info.size = len(self.data)
        return info


def write_payload(
    directory: pathlib.Path,
    entries: tuple[Entry, ...],
    name: str = "rootfs-arm64-v8a.tzst",
) -> pathlib.Path:
    """A zstd-compressed tar holding `entries` in order, links and directories included."""
    payload = io.BytesIO()
    with tarfile.open(fileobj=payload, mode="w", format=tarfile.PAX_FORMAT) as archive:
        for entry in entries:
            body = None if entry.directory or entry.link is not None else io.BytesIO(entry.data)
            archive.addfile(entry.tarinfo(), body)
    path = directory / name
    path.write_bytes(zstd.compress(payload.getvalue()))
    return path


def problems_for(members: tuple[tuple[str, bytes], ...]) -> list[str]:
    """What the gate reports for one synthetic blob of `members`."""
    with tempfile.TemporaryDirectory() as tmp:
        return list(read_payload(write_tzst(pathlib.Path(tmp), members)).problems)


class VerdictTest(unittest.TestCase):
    def test_a_payload_that_keeps_the_material_a_build_needs_is_accepted(self) -> None:
        self.assertEqual([], problems_for(CLEAN))

    def test_a_stripped_aarch64_elf_is_accepted(self) -> None:
        members = (("usr/lib/python3.12/site-packages/x/_x.so", elf_with_sections((".text",))),)
        self.assertEqual([], problems_for(members))

    def test_windows_debug_symbols_are_refused_with_their_path(self) -> None:
        members = CLEAN + (("usr/lib/python3.12/site-packages/debugpy/attach/attach_x86.pdb", b"d" * 10),)
        problems = problems_for(members)
        self.assertEqual(1, len(problems))
        self.assertIn("attach_x86.pdb", problems[0])
        self.assertIn("debug symbols", problems[0])

    def test_source_maps_are_refused_with_their_path(self) -> None:
        members = CLEAN + (("usr/lib/python3.12/site-packages/nbdime/static/nbdime.js.map", b"m" * 10),)
        problems = problems_for(members)
        self.assertEqual(1, len(problems))
        self.assertIn("nbdime.js.map", problems[0])
        self.assertIn("source maps", problems[0])

    def test_vendored_sources_are_refused_with_their_path(self) -> None:
        members = CLEAN + (
            ("usr/lib/python3.12/site-packages/debugpy/_vendored/pydevd/pydevd_cython.c", b"c" * 10),
            ("usr/lib/python3.12/site-packages/debugpy/_vendored/pydevd/windows/attach.cpp", b"p" * 10),
        )
        problems = problems_for(members)
        self.assertEqual(2, len(problems))
        self.assertIn("pydevd_cython.c", " ".join(problems))
        self.assertIn("vendored sources", " ".join(problems))

    def test_an_aarch64_elf_with_debug_sections_is_refused_naming_the_sections(self) -> None:
        members = (
            (
                "usr/lib/python3.12/site-packages/scipy/linalg/_flapack.so",
                elf_with_sections((".debug_info", ".symtab")),
            ),
        )
        problems = problems_for(members)
        self.assertEqual(1, len(problems))
        self.assertIn("_flapack.so", problems[0])
        self.assertIn(".debug_info", problems[0])
        self.assertIn(".symtab", problems[0])

    def test_an_elf_for_another_machine_is_not_the_payloads_business(self) -> None:
        members = (
            (
                "usr/lib/python3.12/site-packages/pydevd/attach/attach_x86_64.so",
                elf_with_sections((".debug_info",), X86_64_MACHINE),
            ),
        )
        self.assertEqual([], problems_for(members))

    def test_the_report_counts_what_it_read(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = write_tzst(pathlib.Path(tmp), CLEAN)
            text = report_text(read_payload(path))
        self.assertIn(str(path), text)
        self.assertIn("ok:", text)
        self.assertIn(f"{len(CLEAN)} regular files", text)

    def test_the_empty_local_hierarchy_the_image_carries_is_accepted(self) -> None:
        members = (
            Entry("usr/local", directory=True),
            Entry("usr/local/bin", directory=True),
            Entry("usr/local/lib", directory=True),
            Entry("usr/local/share", directory=True),
        )
        with tempfile.TemporaryDirectory() as tmp:
            reading = read_payload(write_payload(pathlib.Path(tmp), members))
        self.assertEqual((), reading.problems)

    def test_a_file_under_usr_local_is_refused_naming_it(self) -> None:
        members = (Entry("usr/local/bin/opencode", b"the harness"),)
        with tempfile.TemporaryDirectory() as tmp:
            problems = read_payload(write_payload(pathlib.Path(tmp), members)).problems
        self.assertEqual(1, len(problems))
        self.assertIn("usr/local/bin/opencode", problems[0])

    def test_the_unused_libpython_shared_library_is_refused_naming_it(self) -> None:
        members = CLEAN + (("opt/gnu/python/lib/libpython3.12.so.1.0", b"e" * 200_000),)
        problems = problems_for(members)
        self.assertEqual(1, len(problems))
        self.assertIn("opt/gnu/python/lib/libpython3.12.so.1.0", problems[0])
        self.assertIn("libpython", problems[0])

    def test_every_libpython_artifact_in_the_gnu_payload_is_refused(self) -> None:
        members = CLEAN + (
            ("opt/gnu/python/lib/libpython3.12.so", b"link"),
            ("opt/gnu/python/lib/libpython3.so", b"shim"),
        )
        problems = problems_for(members)
        self.assertEqual(2, len(problems))
        self.assertIn("opt/gnu/python/lib/libpython3.12.so", " ".join(problems))
        self.assertIn("opt/gnu/python/lib/libpython3.so", " ".join(problems))

    def test_a_link_under_usr_local_is_refused_naming_it(self) -> None:
        members = (Entry("usr/local/bin/npm", link="/usr/lib/node_modules/npm/bin/npm-cli.js"),)
        with tempfile.TemporaryDirectory() as tmp:
            problems = read_payload(write_payload(pathlib.Path(tmp), members)).problems
        self.assertEqual(1, len(problems))
        self.assertIn("usr/local/bin/npm", problems[0])


class ContainmentTest(unittest.TestCase):
    """The members `ArchiveContainment` refuses, read off the blobs in the order a Space installs them."""

    def problems_of(self, *blobs: tuple[Entry, ...]) -> tuple[str, ...]:
        with tempfile.TemporaryDirectory() as tmp:
            paths = tuple(
                write_payload(pathlib.Path(tmp), blob, name=f"blob-{index}.tzst") for index, blob in enumerate(blobs)
            )
            return read_containment(paths).problems

    def test_the_shapes_the_shipped_payloads_carry_are_accepted(self) -> None:
        entries = (
            Entry("bin", directory=True),
            Entry("bin/cat", link="/bin/busybox"),
            Entry("usr/lib/libz.so", link="../../bin/busybox"),
            Entry("bin/busybox", b"elf"),
        )
        self.assertEqual((), self.problems_of(entries))

    def test_a_root_entry_is_accepted(self) -> None:
        self.assertEqual((), self.problems_of((Entry(".", directory=True),)))

    def test_a_link_target_that_leaves_the_space_is_refused_naming_it(self) -> None:
        problems = self.problems_of((Entry("escape", link="../../outside"),))
        self.assertEqual(1, len(problems))
        self.assertIn("escape", problems[0])
        self.assertIn("../../outside", problems[0])
        self.assertIn("blob-0.tzst", problems[0])

    def test_an_entry_under_a_link_that_leaves_the_space_is_refused_naming_it(self) -> None:
        problems = self.problems_of((Entry("carrier", link="/srv/http"), Entry("carrier/payload", b"escaped")))
        self.assertEqual(1, len(problems))
        self.assertIn("carrier/payload", problems[0])
        self.assertIn("blob-0.tzst", problems[0])

    def test_a_link_in_one_blob_refuses_an_entry_of_the_blob_installed_over_it(self) -> None:
        carrier = (Entry("carrier", link="/srv/http"),)
        written = (Entry("carrier/payload", b"escaped"),)
        problems = self.problems_of(carrier, written)
        self.assertEqual(1, len(problems))
        self.assertIn("carrier/payload", problems[0])
        self.assertIn("blob-1.tzst", problems[0])

    def test_it_counts_every_member_it_read(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            directory = pathlib.Path(tmp)
            linked = (Entry("bin", directory=True), Entry("bin/cat", link="busybox"))
            first = write_payload(directory, linked, "a.tzst")
            second = write_payload(directory, (Entry("opt/gnu/python3.12", b"elf"),), "b.tzst")
            reading = read_containment((first, second))
        self.assertEqual(((first, 2), (second, 1)), reading.members)
        self.assertEqual(3, reading.total)


class MainTest(unittest.TestCase):
    def test_it_exitsOneAndNamesTheRefusedMember(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = write_tzst(pathlib.Path(tmp), (("usr/lib/python3.12/site-packages/x/attach_x86.pdb", b"d" * 10),))
            output = io.StringIO()
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                status = main([str(path)])
        self.assertEqual(1, status)
        self.assertIn("attach_x86.pdb", output.getvalue())

    def test_it_exitsZeroOnABlobThatCarriesNothingRefused(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = write_tzst(pathlib.Path(tmp), CLEAN)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                status = main([str(path)])
        self.assertEqual(0, status)
        self.assertIn("ok:", output.getvalue())

    def test_a_blob_whose_link_carries_an_entry_out_is_refused(self) -> None:
        entries = (Entry("carrier", link="/srv/http"), Entry("carrier/payload", b"escaped"))
        with tempfile.TemporaryDirectory() as tmp:
            path = write_payload(pathlib.Path(tmp), entries)
            output = io.StringIO()
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                status = main([str(path)])
        self.assertEqual(1, status)
        self.assertIn("carrier/payload", output.getvalue())

    def test_a_file_that_is_not_a_tzst_is_refused_naming_it(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "not-a-rootfs.tzst"
            path.write_bytes(b"not a zstd tar")
            output = io.StringIO()
            with contextlib.redirect_stdout(output), contextlib.redirect_stderr(output):
                status = main([str(path)])
        self.assertEqual(1, status)
        self.assertIn(str(path), output.getvalue())


if __name__ == "__main__":
    unittest.main()
