#!/usr/bin/env python3
"""Refuses a shipped rootfs blob that still carries material a Space never loads.

The four classes are the ones `strip_rootfs_payload.py` removes (ADR-0201): Windows debug symbols
(`*.pdb`), source maps (`*.map`), the generated C a compiled extension was built from (`*.c`,
`*.cpp`), and the `.debug_*` sections and symbol tables a shared object still carries. The suffix
rule is imported from the filter rather than restated, so a class cannot be dropped by one and
refused by the other.

**A gate, not a measurement**: it exits 1 naming each member and its class, and 0 when the blob
carries none of them. Its subject is the *shipped* `.tzst`, the one `tools/rootfs/build.sh` and
`build-gnu.sh` export and `.github/workflows/release.yml` builds the APK around.

It reads the stream through the `zstd` binary (`scripts/read_rootfs_payload.py`), so it runs on the
release runner's Python 3.12 as well as the host's 3.14.

    python3 scripts/check_rootfs_payload.py build/rootfs/rootfs-arm64-v8a.tzst build/rootfs/gnu-arm64-v8a.tzst

Tests in check_rootfs_payload_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import pathlib
import struct
import sys
from collections.abc import Sequence
from typing import IO

from read_rootfs_payload import member_path, open_rootfs
from stage_proot import ELF64_HEADER_SIZE
from stage_proot_patched import is_aarch64_elf64
from strip_rootfs_payload import drop_reason

#: The sections `strip --strip-unneeded` removes: the DWARF trees and the full symbol table.
DEBUG_SECTION_PREFIX = ".debug"
SYMBOL_TABLE_SECTIONS = frozenset({".symtab", ".strtab"})


@dataclasses.dataclass(frozen=True)
class PayloadReading:
    """One blob as the gate read it: how many regular files, and every way they are wrong."""

    path: pathlib.Path
    files: int
    problems: tuple[str, ...]


@dataclasses.dataclass(frozen=True)
class _Section:
    """One section header's name-table pointer and its extent in the file."""

    name: int
    offset: int
    size: int


def _section_header(payload: bytes, section_offset: int, entry_size: int, index: int) -> _Section | None:
    """The section header at [index], or `None` when the table is shorter than it claims."""
    at = section_offset + index * entry_size
    if at + 64 > len(payload):
        return None
    name, _type, _flags, _address, offset, size = struct.unpack_from("<IIQQQQ", payload, at)
    return _Section(name=name, offset=offset, size=size)


def _section_names(payload: bytes) -> tuple[str, ...]:
    """Every section name the ELF64 in [payload] carries, or `()` for anything else."""
    if len(payload) < ELF64_HEADER_SIZE or payload[:4] != b"\x7fELF" or payload[4] != 2:
        return ()
    (section_offset,) = struct.unpack_from("<Q", payload, 0x28)
    entry_size, count, names_index = struct.unpack_from("<HHH", payload, 0x3A)
    if section_offset == 0 or count == 0 or names_index >= count:
        return ()
    table = _section_header(payload, section_offset, entry_size, names_index)
    if table is None:
        return ()
    names = payload[table.offset : table.offset + table.size]
    return tuple(_section_name(payload, section_offset, entry_size, index, names) for index in range(count))


def _section_name(payload: bytes, section_offset: int, entry_size: int, index: int, names: bytes) -> str:
    """One section's name, read through the string table the ELF names."""
    header = _section_header(payload, section_offset, entry_size, index)
    if header is None:
        return ""
    end = names.find(b"\0", header.name)
    return names[header.name : end if end >= 0 else len(names)].decode("latin1")


def leftover_sections(payload: bytes) -> tuple[str, ...]:
    """The debug sections and symbol tables an aarch64 ELF still carries, in table order.

    ```
    leftover_sections(elf_bytes)  # -> (".debug_info", ".symtab")
    ```
    """
    if not is_aarch64_elf64(payload):
        return ()
    return tuple(
        name
        for name in _section_names(payload)
        if name.startswith(DEBUG_SECTION_PREFIX) or name in SYMBOL_TABLE_SECTIONS
    )


def _suffix_problem(path: pathlib.Path, name: str, reason: str) -> str:
    """The problem a dropped suffix is, naming the member and the command that removes it."""
    return f"{path}: {name} is {reason}; expected a payload without it - run scripts/strip_rootfs_payload.py"


def _un_stripped_problem(path: pathlib.Path, name: str, sections: tuple[str, ...]) -> str:
    """The problem a shared object's remaining debug sections are."""
    return (
        f"{path}: {name} carries {', '.join(sections)}; expected an ELF stripped of its debug sections and "
        "symbol tables - run scripts/strip_rootfs_payload.py"
    )


def _elf_problem(path: pathlib.Path, name: str, payload: IO[bytes]) -> str | None:
    """The problem an ELF member's remaining debug sections are, or `None` when it is stripped."""
    head = payload.read(ELF64_HEADER_SIZE)
    if not is_aarch64_elf64(head):
        return None
    sections = leftover_sections(head + payload.read())
    if not sections:
        return None
    return _un_stripped_problem(path, name, sections)


def read_payload(path: pathlib.Path) -> PayloadReading:
    """Every way the payload at [path] still carries material a Space never loads.

    ```
    read_payload(path).problems  # -> ("…/attach_x86.pdb is debug symbols; …",)
    ```
    """
    files = 0
    problems: list[str] = []
    with open_rootfs(path) as archive:
        for member in archive:
            if not member.isfile():
                continue
            files += 1
            name = member_path(member.name)
            reason = drop_reason(name)
            if reason:
                problems.append(_suffix_problem(path, name, reason))
                continue
            payload = archive.extractfile(member)
            if payload is None:
                continue
            problem = _elf_problem(path, name, payload)
            if problem is not None:
                problems.append(problem)
    return PayloadReading(path=path, files=files, problems=tuple(problems))


def report_text(reading: PayloadReading) -> str:
    """What was read and what is wrong with it, as one printable block."""
    rows = [
        f"rootfs: {reading.path}",
        f"files: {reading.files} regular files",
        *(reading.problems or ["ok: no debug symbols, source maps, vendored sources or unstripped ELF"]),
    ]
    return "\n".join(rows)


def main(argv: Sequence[str] | None = None) -> int:
    """Exit 1 naming each refused member across the blobs given; 0 when they all read clean."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("rootfs", type=pathlib.Path, nargs="+", help="a shipped .tzst rootfs")
    arguments = parser.parse_args(argv)
    problems: list[str] = []
    for path in arguments.rootfs:
        try:
            reading = read_payload(path)
        except ValueError as error:
            print(error, file=sys.stderr)
            return 1
        print(report_text(reading))
        problems.extend(reading.problems)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
