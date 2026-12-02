#!/usr/bin/env python3
"""What each group of an APK occupies, read from its own central directory.

An APK's zip table already carries every entry's stored and uncompressed size, so the payload groups -
the assets, the dex files, each ABI's native libraries and resources - are a read of the archive, not
a decompression. This is the whole-APK half of `read_apk_native_libs.py`, which reads only the `lib/`
entries and only their ELF metadata.

**A measurement, not a gate.** It prints the groups, their share and the largest entries, and exits 0.

    python3 scripts/read_apk_payload.py app/build/outputs/apk/debug/app-debug.apk
    python3 scripts/read_apk_payload.py app-debug.apk --prefix assets/space-tools/

Tests in read_apk_payload_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import pathlib
import re
import sys
import zipfile

_CLASSES_DEX = re.compile(r"^classes\d*\.dex$")
_MB = 1_000_000


@dataclasses.dataclass(frozen=True)
class PayloadEntry:
    """One file in the APK's zip table, with the two sizes the platform stores for it."""

    name: str
    stored_bytes: int
    uncompressed_bytes: int


@dataclasses.dataclass(frozen=True)
class PayloadGroup:
    """Every entry that is the same kind of payload, added up."""

    name: str
    entries: int
    stored_bytes: int
    uncompressed_bytes: int


@dataclasses.dataclass(frozen=True)
class ApkPayload:
    """One APK's zip table, ready to be grouped, listed and compared."""

    path: pathlib.Path
    apk_bytes: int
    entries: tuple[PayloadEntry, ...]

    @property
    def payload_bytes(self) -> int:
        """Every entry's stored bytes added: what the archive carries before zip overhead."""
        return sum(entry.stored_bytes for entry in self.entries)

    def groups(self) -> tuple[PayloadGroup, ...]:
        """The payload kinds, largest first, each with its count and both byte totals."""
        counted: dict[str, list[int]] = {}
        for entry in self.entries:
            totals = counted.setdefault(group_of(entry.name), [0, 0, 0])
            totals[0] += 1
            totals[1] += entry.stored_bytes
            totals[2] += entry.uncompressed_bytes
        rows = tuple(PayloadGroup(name, totals[0], totals[1], totals[2]) for name, totals in counted.items())
        return tuple(sorted(rows, key=lambda row: (-row.stored_bytes, row.name)))

    def largest(self, count: int) -> tuple[PayloadEntry, ...]:
        """The [count] entries that occupy the most stored bytes, largest first."""
        ordered = sorted(self.entries, key=lambda entry: (-entry.stored_bytes, entry.name))
        return tuple(ordered[:count])

    def entries_under(self, prefix: str) -> tuple[PayloadEntry, ...]:
        """Every entry whose name starts with [prefix], in name order."""
        return tuple(sorted((entry for entry in self.entries if entry.name.startswith(prefix)), key=lambda e: e.name))


def group_of(name: str) -> str:
    """The payload kind an entry belongs to: assets, dex, lib/<abi>, res, manifest, META-INF or other.

    ```
    group_of("lib/arm64-v8a/libzstd.so")  # -> "lib/arm64-v8a"
    ```
    """
    if name.startswith("assets/"):
        return "assets"
    if name.startswith("lib/"):
        parts = name.split("/")
        if len(parts) >= 3:
            return f"lib/{parts[1]}"
        return "lib"
    if _CLASSES_DEX.match(name):
        return "dex"
    if name.startswith("res/") or name == "resources.arsc":
        return "res"
    if name == "AndroidManifest.xml":
        return "manifest"
    if name.startswith("META-INF/"):
        return "META-INF"
    return "other"


def read_apk(path: pathlib.Path) -> ApkPayload:
    """Every file in the APK at [path], read from its central directory.

    ```
    read_apk(pathlib.Path("app-debug.apk")).payload_bytes  # -> 244503000
    ```
    """
    try:
        archive = zipfile.ZipFile(path)
    except (OSError, zipfile.BadZipFile) as error:
        raise ValueError(f"{path}: not a readable APK (a zip with a central directory); got {error}") from error
    with archive:
        entries = tuple(
            PayloadEntry(info.filename, info.compress_size, info.file_size)
            for info in archive.infolist()
            if not info.is_dir()
        )
    if not entries:
        raise ValueError(f"{path}: the APK holds no entries; expected at least one packaged file")
    return ApkPayload(path=path, apk_bytes=path.stat().st_size, entries=entries)


def _header() -> str:
    return f"{'group':<16}{'entries':>8}{'stored':>14}{'uncompressed':>16}{'share':>9}{'MB':>9}"


def _group_row(group: PayloadGroup, payload_bytes: int) -> str:
    share = 100.0 * group.stored_bytes / payload_bytes
    return (
        f"{group.name:<16}{group.entries:>8}{group.stored_bytes:>14}{group.uncompressed_bytes:>16}"
        f"{share:>8.1f}%{group.stored_bytes / _MB:>9.1f}"
    )


def _total_row(payload: ApkPayload) -> str:
    entries = sum(group.entries for group in payload.groups())
    uncompressed = sum(group.uncompressed_bytes for group in payload.groups())
    return (
        f"{'total':<16}{entries:>8}{payload.payload_bytes:>14}{uncompressed:>16}"
        f"{'100.0%':>9}{payload.payload_bytes / _MB:>9.1f}"
    )


def report(payload: ApkPayload, top: int = 10) -> str:
    """The group table, the zip overhead and the largest entries, as one printable block."""
    rows = [
        f"apk: {payload.path}",
        f"apk_bytes: {payload.apk_bytes}",
        f"payload_bytes: {payload.payload_bytes}",
        _header(),
    ]
    rows.extend(_group_row(group, payload.payload_bytes) for group in payload.groups())
    rows.append(_total_row(payload))
    rows.append(f"zip overhead: {payload.apk_bytes - payload.payload_bytes} bytes")
    rows.append("largest entries:")
    rows.append(f"{'stored':>12}{'uncompressed':>14}  entry")
    rows.extend(
        f"{entry.stored_bytes:>12}{entry.uncompressed_bytes:>14}  {entry.name}" for entry in payload.largest(top)
    )
    return "\n".join(rows)


def prefix_report(payload: ApkPayload, prefix: str) -> str:
    """The entries under [prefix], with their sizes and totals; a prefix that matches nothing fails."""
    found = payload.entries_under(prefix)
    if not found:
        raise ValueError(f"{payload.path}: no entry starts with {prefix!r}; expected a path under the APK's entries")
    stored = sum(entry.stored_bytes for entry in found)
    uncompressed = sum(entry.uncompressed_bytes for entry in found)
    rows = [f"prefix: {prefix}", f"entries: {len(found)}", f"{'stored':>12}{'uncompressed':>14}  entry"]
    rows.extend(f"{entry.stored_bytes:>12}{entry.uncompressed_bytes:>14}  {entry.name}" for entry in found)
    rows.append(f"total: {len(found)} entries, {stored} stored, {uncompressed} uncompressed")
    return "\n".join(rows)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", type=pathlib.Path, help="an APK to read")
    parser.add_argument("--prefix", default=None, help="list the entries under this path instead of the groups")
    parser.add_argument("--top", type=int, default=10, help="how many largest entries to print (default 10)")
    arguments = parser.parse_args(argv)
    if arguments.top < 1:
        parser.error(f"--top must be at least 1, got {arguments.top}")
    payload = read_apk(arguments.apk)
    if arguments.prefix is not None:
        print(prefix_report(payload, arguments.prefix))
        return 0
    print(report(payload, arguments.top))
    return 0


if __name__ == "__main__":
    sys.exit(main())
