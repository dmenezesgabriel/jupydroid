#!/usr/bin/env python3
"""Rewrites a shipped rootfs `.tzst` without the material a Space never loads.

A Space runs the tree; it does not build, debug or read sources from it. Three classes ship anyway,
because a wheel or a container image carries them: Windows debug symbols (`*.pdb`), the source maps
a browser fetches only in devtools (`*.map`), and the generated C a compiled extension was built
from (`*.c`, `*.cpp`). The fourth is inside the binaries themselves: `strip --strip-unneeded`
removes the `.debug_*` sections and `.symtab` that a wheel's shared object still carries
(ADR-0201). The fifth is the gnu payload's unused Python shared library under
`opt/gnu/python/lib/libpython*`: its interpreter statically embeds CPython, no ELF in the payload
names `libpython` in `DT_NEEDED`, and no compiler ships. The musl image's own
`usr/lib/libpython3.12.so.1.0` is linked by its interpreter and stays.

What it may not remove is the material a build needs: every `*.h`, the `*.pyi` stubs a type checker
reads, the `*.a` archives a link step uses, `scipy`'s `*.pxd`, and the bytecode a wheel ships. The
rule is a suffix, not a directory, so `numpy`'s own `include/` - what a downstream extension compiles
against - stays whole, and so does whatever `usr/include` holds.

One script for both payloads: `tools/rootfs/build.sh` and `build-gnu.sh` call it after the export,
before they record the manifest, so the hash and the byte count describe the blob that ships.

    python3 scripts/strip_rootfs_payload.py build/rootfs/rootfs-arm64-v8a.tzst
    python3 scripts/strip_rootfs_payload.py build/rootfs/gnu-arm64-v8a.tzst --output /tmp/gnu.tzst

`--strip` is the strip command, split the way a shell would. The default is binutils' own `strip`,
native on the arm64 host the release builds on; a host whose binutils is x86-only needs a command
that reads aarch64 ELFs, the way `build.sh` documents a binfmt handler:

    --strip 'aarch64-linux-gnu-strip'

Tests in strip_rootfs_payload_test.py; the gate that refuses an unfiltered blob is
check_rootfs_payload.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import hashlib
import pathlib
import shlex
import subprocess
import sys
import tarfile
import tempfile
from collections.abc import Sequence

from read_rootfs_payload import member_path, open_rootfs
from stage_proot import ELF64_HEADER_SIZE
from stage_proot_patched import is_aarch64_elf64

#: What a Space never loads, by suffix, with the reason the report prints.
DROPPED_SUFFIXES: dict[str, str] = {
    ".pdb": "debug symbols",
    ".map": "source maps",
    ".c": "vendored sources",
    ".cpp": "vendored sources",
}

#: The gnu payload's unused CPython shared library: the interpreter embeds CPython and no ELF
#: links it, so its `libpython*` files under this directory are shed. Never applied to the musl
#: image, whose interpreter does link libpython.
GNU_LIBPYTHON_DIRECTORY = "opt/gnu/python/lib/"
GNU_LIBPYTHON_PREFIX = "libpython"
GNU_LIBPYTHON_REASON = "unused libpython"

#: The members handed to `strip` per invocation: argv has a length limit, and one command per file
#: turns a cross-host wrapper into one container start per file.
STRIP_BATCH = 64

#: The same compression `build.sh`'s `docker export | zstd` uses, so a rewritten blob is the size
#: the export produces rather than a second ratio.
ZSTD_COMPRESS = ("zstd", "-19", "-T0", "-c", "-q")


@dataclasses.dataclass(frozen=True)
class RemovedClass:
    """One class the filter removed (a suffix or a named library), and what it cost."""

    label: str
    reason: str
    files: int
    bytes: int


@dataclasses.dataclass(frozen=True)
class StripReport:
    """What one blob carried, what the filter took out, and what the shipped blob measures."""

    source: pathlib.Path
    output: pathlib.Path
    before_bytes: int
    after_bytes: int
    removed: tuple[RemovedClass, ...]
    stripped_members: int
    stripped_bytes_saved: int
    sha256: str


@dataclasses.dataclass(frozen=True)
class _Scan:
    """The first pass's two answers: what was dropped, and where each aarch64 ELF was written."""

    removed: tuple[RemovedClass, ...]
    extracted: dict[str, pathlib.Path]


def drop_reason(name: str) -> str | None:
    """Why [name] is removed from the payload, or `None` when a Space may need it.

    ```
    drop_reason("usr/lib/python3.12/site-packages/x/attach_x86.pdb")  # -> "debug symbols"
    drop_reason("opt/gnu/python/lib/libpython3.12.so.1.0")            # -> "unused libpython"
    ```
    """
    path = pathlib.PurePosixPath(name)
    if name.startswith(GNU_LIBPYTHON_DIRECTORY) and path.name.startswith(GNU_LIBPYTHON_PREFIX):
        if path.name.endswith(".so") or ".so." in path.name:
            return GNU_LIBPYTHON_REASON
    return DROPPED_SUFFIXES.get(path.suffix.lower())


def _class_label(name: str) -> str:
    """The report row a dropped [name] belongs to: its suffix, or `libpython`."""
    if drop_reason(name) == GNU_LIBPYTHON_REASON:
        return "libpython"
    return pathlib.PurePosixPath(name).suffix.lower()


def _scan(source: pathlib.Path, work_dir: pathlib.Path) -> _Scan:
    """Counts the dropped suffixes and writes every aarch64 ELF out for `strip`, in one pass."""
    counted: dict[str, list[int]] = {}
    extracted: dict[str, pathlib.Path] = {}
    with open_rootfs(source) as archive:
        for index, member in enumerate(archive):
            name = member_path(member.name)
            if not member.isfile():
                continue
            reason = drop_reason(name)
            if reason:
                totals = counted.setdefault(_class_label(name), [0, 0])
                totals[0] += 1
                totals[1] += member.size
                continue
            elf = _extract_elf(archive, member, work_dir / str(index))
            if elf is not None:
                extracted[name] = elf
    return _Scan(removed=_removed_classes(counted), extracted=extracted)


def _extract_elf(archive: tarfile.TarFile, member: tarfile.TarInfo, path: pathlib.Path) -> pathlib.Path | None:
    """Writes an aarch64 ELF member to [path] for `strip`, or returns `None` when it is something else."""
    payload = archive.extractfile(member)
    if payload is None:
        return None
    head = payload.read(ELF64_HEADER_SIZE)
    if not is_aarch64_elf64(head):
        return None
    path.write_bytes(head + payload.read())
    return path


def _removed_classes(counted: dict[str, list[int]]) -> tuple[RemovedClass, ...]:
    """The report's rows, one per class the filter dropped, in label order."""
    return tuple(
        RemovedClass(
            label,
            GNU_LIBPYTHON_REASON if label == "libpython" else DROPPED_SUFFIXES[label],
            totals[0],
            totals[1],
        )
        for label, totals in sorted(counted.items())
    )


def _run_strip(strip_command: Sequence[str], extracted: dict[str, pathlib.Path]) -> int:
    """Strips every extracted ELF in place and returns the bytes removed; raises naming what failed."""
    if not extracted:
        return 0
    before = sum(path.stat().st_size for path in extracted.values())
    paths = [str(path) for path in extracted.values()]
    for start in range(0, len(paths), STRIP_BATCH):
        batch = paths[start : start + STRIP_BATCH]
        _strip_batch(strip_command, batch)
    after = sum(path.stat().st_size for path in extracted.values())
    return before - after


def _strip_batch(strip_command: Sequence[str], batch: list[str]) -> None:
    """Runs one `strip` over `batch`, raising with the command, the first path and strip's own reason."""
    try:
        completed = subprocess.run([*strip_command, "--strip-unneeded", *batch], capture_output=True, check=False)
    except FileNotFoundError as error:
        raise ValueError(
            f"strip command {shlex.join(strip_command)!r} is not on PATH; expected a strip that reads aarch64 "
            f"ELFs, e.g. --strip 'aarch64-linux-gnu-strip' on an x86_64 host; got {error}",
        ) from error
    if completed.returncode == 0:
        return
    tail = completed.stderr.decode("utf-8", "replace").strip()
    raise ValueError(
        f"strip {shlex.join(strip_command)!r} failed with {completed.returncode} on {len(batch)} files "
        f"starting {batch[0]!r}; expected a strip that reads aarch64 ELFs, got: {tail}",
    )


def _write_payload(
    source: pathlib.Path,
    output: pathlib.Path,
    extracted: dict[str, pathlib.Path],
) -> None:
    """Streams `source` into `output`, dropping the three file classes and substituting stripped ELFs."""
    temporary = output.with_name(f"{output.name}.tmp")
    with temporary.open("wb") as raw:
        compressor = subprocess.Popen([*ZSTD_COMPRESS], stdin=subprocess.PIPE, stdout=raw)
        stream = compressor.stdin
        if stream is None:
            raise ValueError(f"{output}: `zstd` produced no input stream; expected the tar to be written into it")
        with tarfile.open(fileobj=stream, mode="w|", format=tarfile.PAX_FORMAT) as writer:
            _copy_members(source, writer, extracted)
        stream.close()
        if compressor.wait() != 0:
            raise ValueError(f"{output}: `zstd` exited {compressor.returncode}; expected the tar to compress")
    temporary.replace(output)


def _copy_members(source: pathlib.Path, writer: tarfile.TarFile, extracted: dict[str, pathlib.Path]) -> None:
    """Every member of [source] the filter keeps, in order, written to [writer]."""
    with open_rootfs(source) as archive:
        for member in archive:
            name = member_path(member.name)
            if drop_reason(name):
                continue
            if member.islnk() and drop_reason(member_path(member.linkname)):
                continue
            rewritten = extracted.get(name)
            if rewritten is None:
                writer.addfile(member, archive.extractfile(member) if member.isfile() else None)
                continue
            member.size = rewritten.stat().st_size
            with rewritten.open("rb") as stripped:
                writer.addfile(member, stripped)


def _sha256(path: pathlib.Path) -> str:
    """The file's sha256, read in chunks so a 100 MB blob is never held in memory."""
    digest = hashlib.sha256()
    with path.open("rb") as payload:
        for chunk in iter(lambda: payload.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def strip_payload(
    source: pathlib.Path,
    output: pathlib.Path,
    *,
    strip_command: Sequence[str] = ("strip",),
    work_dir: pathlib.Path | None = None,
) -> StripReport:
    """Writes `source` to `output` without its debug symbols, source maps or vendored sources.

    ```
    strip_payload(path, path)  # rewrites the blob in place, atomically
    ```
    """
    before_bytes = source.stat().st_size
    with tempfile.TemporaryDirectory(dir=work_dir, prefix="strip-rootfs-") as temporary:
        scan = _scan(source, pathlib.Path(temporary))
        saved = _run_strip(strip_command, scan.extracted)
        _write_payload(source, output, scan.extracted)
    return StripReport(
        source=source,
        output=output,
        before_bytes=before_bytes,
        after_bytes=output.stat().st_size,
        removed=scan.removed,
        stripped_members=len(scan.extracted),
        stripped_bytes_saved=saved,
        sha256=_sha256(output),
    )


def report_text(report: StripReport) -> str:
    """What the filter read and removed, as one printable block."""
    rows = [
        f"rootfs: {report.source}",
        f"before: {report.before_bytes:,} B",
        f"after: {report.after_bytes:,} B",
        "dropped:",
    ]
    rows.extend(
        f"  {removed.label:<10}{removed.files:>6} files{removed.bytes:>14,} B  {removed.reason}"
        for removed in report.removed
    )
    if not report.removed:
        rows.append("  nothing: the blob carries no debug symbols, source maps, vendored sources or unused libpython")
    rows.append(
        f"stripped: {report.stripped_members} aarch64 ELF members, {report.stripped_bytes_saved:,} B of "
        "debug sections and symbol tables",
    )
    rows.append(f"sha256: {report.sha256}")
    return "\n".join(rows)


def main(argv: Sequence[str] | None = None) -> int:
    """Rewrites the blob, prints the report and returns 0; returns 1 when the blob or strip fails."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("rootfs", type=pathlib.Path, help="the .tzst the build exported")
    parser.add_argument("--output", type=pathlib.Path, help="where to write it (default: in place)")
    parser.add_argument("--strip", default="strip", help="the strip command line (default: 'strip')")
    parser.add_argument("--work-dir", type=pathlib.Path, help="where the extracted ELFs wait (default: the temp dir)")
    arguments = parser.parse_args(argv)
    output = arguments.output or arguments.rootfs
    try:
        report = strip_payload(
            arguments.rootfs,
            output,
            strip_command=tuple(shlex.split(arguments.strip)),
            work_dir=arguments.work_dir,
        )
    except ValueError as error:
        print(error, file=sys.stderr)
        return 1
    except OSError as error:
        print(f"{arguments.rootfs}: {error}", file=sys.stderr)
        return 1
    print(report_text(report))
    return 0


if __name__ == "__main__":
    sys.exit(main())
