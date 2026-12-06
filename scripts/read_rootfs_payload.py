#!/usr/bin/env python3
"""What a shipped rootfs carries, read from the tzst the APK actually ships.

The rootfs is a zstd-compressed tar, so its own member table is the payload reading: uncompressed
bytes by path group, the largest files and the compressed blob beside them. It answers what the
104 MB asset costs when extracted and which part of the tree carries it - the tests, docs, caches
and language packages that a rootfs accumulates.

The stream is decompressed by the `zstd` binary rather than `tarfile`'s `r:zst`: that mode arrived
in Python 3.14, and the release workflow's runner is 3.12, where the same members are read by
`scripts/check_rootfs_payload.py`. `zstd` is already what `tools/rootfs/build.sh` compresses with.

**A measurement, not a gate.** It prints the groups and the largest members, and exits 0.

    python3 scripts/read_rootfs_payload.py rootfs-arm64-v8a.tzst
    python3 scripts/read_rootfs_payload.py rootfs-arm64-v8a.tzst --depth 3 --prefix usr/lib/python3.12/site-packages

Tests in read_rootfs_payload_test.py.
"""

from __future__ import annotations

import argparse
import contextlib
import dataclasses
import pathlib
import subprocess
import sys
import tarfile
from collections.abc import Iterator

_MB = 1_000_000

#: zstd's own decompressor: `-d` decode, `-c` to stdout, so a stream is all that is read.
ZSTD_DECOMPRESS = ("zstd", "-d", "-c", "-q")


@contextlib.contextmanager
def open_rootfs(path: pathlib.Path) -> Iterator[tarfile.TarFile]:
    """The tar members of the shipped rootfs at [path], streamed out of the `zstd` binary.

    ```
    with open_rootfs(path) as archive:  # -> the Space's tree, member by member
        names = [member.name for member in archive]
    ```
    """
    try:
        process = subprocess.Popen([*ZSTD_DECOMPRESS, str(path)], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    except FileNotFoundError as error:
        raise ValueError(f"{path}: needs the `zstd` binary on PATH; got {error}") from error
    try:
        stream = process.stdout
        if stream is None:
            raise ValueError(f"{path}: `zstd` produced no output stream; expected the decompressed tar on stdout")
        with tarfile.open(fileobj=stream, mode="r|") as archive:
            yield archive
    except tarfile.ReadError as error:
        raise ValueError(f"{path}: not a readable .tzst rootfs (a zstd-compressed tar); got {error}") from error
    finally:
        if process.stdout is not None:
            process.stdout.close()
        if process.poll() is None:
            process.kill()
        process.wait()


@dataclasses.dataclass(frozen=True)
class RootfsMember:
    """One regular file in the rootfs tar."""

    path: str
    bytes: int


@dataclasses.dataclass(frozen=True)
class RootfsGroup:
    """Every member under one directory prefix, added up."""

    name: str
    files: int
    bytes: int


@dataclasses.dataclass(frozen=True)
class RootfsPayload:
    """One rootfs tzst's member table, ready to be grouped and listed."""

    path: pathlib.Path
    compressed_bytes: int
    members: tuple[RootfsMember, ...]

    @property
    def uncompressed_bytes(self) -> int:
        """Every regular member's size added: what the tree occupies when extracted."""
        return sum(member.bytes for member in self.members)

    def groups(self, depth: int = 2, prefix: str = "") -> tuple[RootfsGroup, ...]:
        """The directory groups at [depth], largest first, optionally bounded by [prefix]."""
        counted: dict[str, list[int]] = {}
        for member in self.members:
            group = group_of(member.path, depth, prefix)
            if group is None:
                continue
            totals = counted.setdefault(group, [0, 0])
            totals[0] += 1
            totals[1] += member.bytes
        rows = tuple(RootfsGroup(name, totals[0], totals[1]) for name, totals in counted.items())
        return tuple(sorted(rows, key=lambda row: (-row.bytes, row.name)))

    def largest(self, count: int, prefix: str = "") -> tuple[RootfsMember, ...]:
        """The [count] biggest members, largest first, optionally bounded by [prefix]."""
        normalized = _normalized(prefix)
        members = (member for member in self.members if member.path.startswith(normalized))
        ordered = sorted(members, key=lambda member: (-member.bytes, member.path))
        return tuple(ordered[:count])


def _normalized(prefix: str) -> str:
    """A prefix as a path boundary: `usr/lib` matches `usr/lib/x`, never `usr/libz/x`."""
    if not prefix or prefix.endswith("/"):
        return prefix
    return f"{prefix}/"


def member_path(name: str) -> str:
    """A tar member's path as the payload tree names it: no `./` prefix and no leading slash.

    ```
    member_path("./usr/bin/python3.12")  # -> "usr/bin/python3.12"
    ```
    """
    while name.startswith("./"):
        name = name[2:]
    return name.lstrip("/")


def group_of(path: str, depth: int, prefix: str = "") -> str | None:
    """The directory group [path] belongs to at [depth], or None when it is outside [prefix].

    ```
    group_of("usr/lib/python3.12/x.py", depth=2)  # -> "usr/lib"
    ```
    """
    normalized = _normalized(prefix)
    if normalized and not path.startswith(normalized):
        return None
    remainder = path[len(normalized) :] if normalized else path
    parts = [part for part in remainder.split("/") if part]
    group_parts = parts[:-1][:depth]
    relative = "/".join(group_parts) if group_parts else "."
    if not normalized:
        return relative
    if relative == ".":
        return normalized.rstrip("/")
    return f"{normalized.rstrip('/')}/{relative}"


def read_rootfs(path: pathlib.Path) -> RootfsPayload:
    """Every regular member of the tzst at [path], with the blob's own compressed size.

    ```
    read_rootfs(pathlib.Path("rootfs-arm64-v8a.tzst")).uncompressed_bytes  # -> 271000000
    ```
    """
    with open_rootfs(path) as archive:
        members = tuple(RootfsMember(member_path(member.name), member.size) for member in archive if member.isfile())
    if not members:
        raise ValueError(f"{path}: the rootfs holds no regular files; expected the Space's extracted tree")
    return RootfsPayload(path=path, compressed_bytes=path.stat().st_size, members=members)


def _header() -> str:
    return f"{'group':<44}{'files':>8}{'bytes':>14}{'share':>9}{'MB':>9}"


def _share(part: int, total: int) -> str:
    return f"{100.0 * part / total:>8.1f}%" if total else f"{'0.0%':>9}"


def _group_row(group: RootfsGroup, total: int) -> str:
    return f"{group.name:<44}{group.files:>8}{group.bytes:>14}{_share(group.bytes, total)}{group.bytes / _MB:>9.1f}"


def _total_row(groups: tuple[RootfsGroup, ...]) -> str:
    files = sum(group.files for group in groups)
    total = sum(group.bytes for group in groups)
    return f"{'total':<44}{files:>8}{total:>14}{'100.0%' if total else '0.0%':>9}{total / _MB:>9.1f}"


def rootfs_report(payload: RootfsPayload, depth: int = 2, prefix: str = "", top: int = 15) -> str:
    """The compressed/uncompressed totals, the group table and the largest files, as one block."""
    normalized = _normalized(prefix)
    groups = payload.groups(depth=depth, prefix=prefix)
    if normalized and not groups:
        raise ValueError(f"{payload.path}: no member starts with {prefix!r}; expected a path under the rootfs")
    total = sum(group.bytes for group in groups)
    rows = [
        f"rootfs: {payload.path}",
        f"compressed_bytes: {payload.compressed_bytes}",
        f"uncompressed_bytes: {payload.uncompressed_bytes}",
        f"files: {len(payload.members)}",
    ]
    if normalized:
        rows.append(f"prefix: {normalized}")
    rows.append(_header())
    rows.extend(_group_row(group, total) for group in groups)
    rows.append(_total_row(groups))
    rows.append("largest files:")
    rows.append(f"{'bytes':>14}  path")
    rows.extend(f"{member.bytes:>14}  {member.path}" for member in payload.largest(top, prefix=prefix))
    return "\n".join(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("rootfs", type=pathlib.Path, help="a shipped .tzst rootfs")
    parser.add_argument("--depth", type=int, default=2, help="path components in each group (default 2)")
    parser.add_argument("--prefix", default="", help="group only the members under this path")
    parser.add_argument("--top", type=int, default=15, help="how many largest files to print (default 15)")
    arguments = parser.parse_args(argv)
    if arguments.depth < 1:
        parser.error(f"--depth must be at least 1, got {arguments.depth}")
    if arguments.top < 1:
        parser.error(f"--top must be at least 1, got {arguments.top}")
    payload = read_rootfs(arguments.rootfs)
    print(rootfs_report(payload, depth=arguments.depth, prefix=arguments.prefix, top=arguments.top))
    return 0


if __name__ == "__main__":
    sys.exit(main())
