#!/usr/bin/env python3
"""Refuses a shipped rootfs blob that still carries material a Space never loads, or a member the
extractor would refuse.

The material classes are the ones `strip_rootfs_payload.py` removes (ADR-0201): Windows debug
symbols (`*.pdb`), source maps (`*.map`), the generated C a compiled extension was built from
(`*.c`, `*.cpp`), the `.debug_*` sections and symbol tables a shared object still carries, and the
gnu payload's unused CPython shared library (`opt/gnu/python/lib/libpython*.so*`). The rule is
imported from the filter rather than restated, so a class cannot be dropped by one and refused by
the other.

The sixth is containment: a member whose name, parent chain or relative link target leaves the
Space it is extracted into is refused by the extractor itself (`ArchiveContainment`, ADR-0207), and
a payload carrying one would fail the install. The blobs are read in the order a Space installs
them, as one tree, so a link in the image is what the overlay's members are read against.

The seventh is a member of `usr/local` that is not a directory. That hierarchy is the Space's: it
survives an image replacement, so an image file there would replace what the user installed
(ADR-0231). The four empty directories `docker export` writes are accepted.

The libpython class, via the same `drop_reason` rule as the filter, is any `libpython*` artifact
in the gnu payload's `opt/gnu/python/lib/` directory: its interpreter statically embeds CPython,
no ELF in that payload lists `libpython` in `DT_NEEDED`, and the musl image's own
`usr/lib/libpython3.12.so.1.0` is linked by its interpreter and stays.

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
import tarfile
from collections.abc import Sequence
from typing import IO

from read_rootfs_payload import member_path, open_rootfs
from stage_proot import ELF64_HEADER_SIZE
from stage_proot_patched import is_aarch64_elf64
from strip_rootfs_payload import drop_reason

#: The sections `strip --strip-unneeded` removes: the DWARF trees and the full symbol table.
DEBUG_SECTION_PREFIX = ".debug"
SYMBOL_TABLE_SECTIONS = frozenset({".symtab", ".strtab"})

#: How many links one member may be resolved through before the chain reads as a loop.
MAX_LINK_HOPS = 40

#: The one directory the shipped image never writes a file into. A Space keeps it across an image
#: replacement, so an image file there would shadow what the user installed (ADR-0231).
LOCAL_HIERARCHY = "usr/local"

#: What a clean report says, one line, so a passing run reads the same every time.
NOTHING_REFUSED = (
    "ok: no debug symbols, source maps, vendored sources, unused libpython, unstripped ELF or file in usr/local"
)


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


def _local_hierarchy_problem(path: pathlib.Path, member: tarfile.TarInfo) -> str | None:
    """The problem a non-directory member of `usr/local` is, or `None` for a directory or elsewhere.

    The image carries the four empty directories and nothing else, because the Space keeps that
    hierarchy across a bump and an image file would replace what the user installed there.

    ```
    _local_hierarchy_problem(path, tarfile.TarInfo("usr/local/bin/opencode"))
    ```
    """
    if member.isdir():
        return None
    name = member_path(member.name)
    if name != LOCAL_HIERARCHY and not name.startswith(f"{LOCAL_HIERARCHY}/"):
        return None
    return (
        f"{path}: {name} is inside {LOCAL_HIERARCHY}; expected an image carrying no file there, because a "
        "Space keeps that directory across an image replacement (ADR-0231)"
    )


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
            if member.isfile():
                files += 1
            local = _local_hierarchy_problem(path, member)
            if local is not None:
                problems.append(local)
                continue
            name = member_path(member.name)
            reason = drop_reason(name)
            if reason:
                problems.append(_suffix_problem(path, name, reason))
                continue
            if not member.isfile():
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
        *(reading.problems or [NOTHING_REFUSED]),
    ]
    return "\n".join(rows)


def spaced_parts(name: str) -> tuple[str, ...] | None:
    """`name` as the components of the path it names inside the Space, or None when it leaves lexically.

    ```
    spaced_parts("./usr/lib/./x")  # -> ("usr", "lib", "x")
    spaced_parts("../outside")     # -> None
    ```
    """
    if name.startswith("/"):
        return None
    parts: list[str] = []
    for part in name.split("/"):
        if part in ("", "."):
            continue
        if part == "..":
            if not parts:
                return None
            parts.pop()
            continue
        parts.append(part)
    return tuple(parts)


@dataclasses.dataclass
class SpacedTree:
    """The links a payload has written so far, so a member is read as the host reads the tree.

    A write follows every link on the way to the file, and the host resolves an absolute target from
    its own root rather than the Space's - which is what carries an entry out of the Space even
    though its own name resolves inside (ADR-0207).
    """

    links: dict[str, str] = dataclasses.field(default_factory=dict)

    def admit(self, member: tarfile.TarInfo) -> str | None:
        """Why the extractor refuses [member], or None when it writes it where the payload means."""
        refusal = self._destination_refusal(member.name)
        if refusal is not None:
            return refusal
        if member.islnk():
            return self._destination_refusal(member.linkname, named_by=member.name)
        if member.issym():
            return self._link_refusal(member)
        return None

    def _destination_refusal(self, name: str, named_by: str | None = None) -> str | None:
        """Why nothing may be written at [name]: the name and every directory above it stay inside."""
        parts = spaced_parts(name)
        if parts is None:
            return f"{named_by or name} names '{name}', outside the Space"
        resolved, why = self._resolve(parts[:-1])
        if resolved is None:
            return f"{named_by or name} passes through '{name}', {why}"
        return None

    def _link_refusal(self, member: tarfile.TarInfo) -> str | None:
        """Why a symlink's target is refused; an accepted one is recorded as the tree now holds it."""
        parts = spaced_parts(member.name)
        if parts is None:
            return f"{member.name} names a link outside the Space"
        target = member.linkname
        if not target.startswith("/"):
            joined = "/".join((*parts[:-1], target))
            if spaced_parts(joined) is None:
                return f"{member.name} -> '{target}' resolves to '{joined}', outside the Space"
        self.links["/".join(parts)] = target
        return None

    def _resolve(self, parts: tuple[str, ...]) -> tuple[tuple[str, ...] | None, str]:
        """[parts] with every link followed as the host follows it, or None and why it leaves."""
        resolved: list[str] = []
        pending = list(parts)
        hops = 0
        while pending:
            part = pending.pop(0)
            if part in ("", "."):
                continue
            if part == "..":
                if not resolved:
                    return None, "which walks above the Space"
                resolved.pop()
                continue
            link = self.links.get("/".join([*resolved, part]))
            if link is None:
                resolved.append(part)
                continue
            hops += 1
            if hops > MAX_LINK_HOPS:
                return None, f"through a chain of more than {MAX_LINK_HOPS} links"
            if link.startswith("/"):
                reached = "/".join([*resolved, part])
                return None, f"through '{reached}' -> '{link}', an absolute path the host reads from its own root"
            pending = [*link.split("/"), *pending]
        return tuple(resolved), ""


@dataclasses.dataclass(frozen=True)
class ContainmentReading:
    """What one containment walk read: each blob's member count in install order, and the refusals."""

    members: tuple[tuple[pathlib.Path, int], ...]
    problems: tuple[str, ...]

    @property
    def total(self) -> int:
        """Every member the walk read, admitted or refused."""
        return sum(count for _path, count in self.members)


def read_containment(paths: Sequence[pathlib.Path]) -> ContainmentReading:
    """Every member the extractor refuses, reading [paths] in the order a Space installs them.

    ```
    read_containment((image, overlay)).problems  # -> ("…/image.tzst: escape -> '../../outside' …",)
    ```
    """
    tree = SpacedTree()
    readings: list[tuple[pathlib.Path, int]] = []
    problems: list[str] = []
    for path in paths:
        members = 0
        with open_rootfs(path) as archive:
            for member in archive:
                members += 1
                refusal = tree.admit(member)
                if refusal is not None:
                    problems.append(f"{path}: {refusal}")
        readings.append((path, members))
    return ContainmentReading(members=tuple(readings), problems=tuple(problems))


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
    try:
        containment = read_containment(arguments.rootfs)
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    for problem in containment.problems:
        print(problem)
    problems.extend(containment.problems)
    if not containment.problems:
        print(f"ok: {containment.total} members over {len(containment.members)} blobs, every one inside the Space")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
