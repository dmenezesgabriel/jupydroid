#!/usr/bin/env python3
"""Refuses an APK that ships native libraries for any ABI but the one a Space runs.

`SpaceAbi` lists arm64-v8a alone: Android's seccomp filter is per-architecture and its x86_64
policy kills musl's libc startup, so no Space can run on another device however the APK is built
(`app/src/main/java/com/jupydroid/app/data/space/SpaceAbi.kt`, ADR-0003). A library for another
ABI is weight nothing on this product ever loads, and `libzstd-jni` publishes all three beside
arm64's.

**A gate, not a measurement**: it exits 1 naming each problem and 0 when the APK carries arm64
alone. It reads the APK's own zip table, through `read_apk_payload.py`.

Its subject is a *release* APK, the one built around a staged rootfs and proot, and it is run in
`.github/workflows/release.yml`. A debug APK built without staging carries no `lib/` group at all,
which this refuses on purpose: a release whose proot did not stage ships an app that cannot execve
the shell it starts.

    python3 scripts/check_shipped_apk.py app/build/outputs/apk/release/app-release.apk

Tests in check_shipped_apk_test.py.
"""

from __future__ import annotations

import argparse
import pathlib
import sys
from collections.abc import Sequence

from read_apk_payload import ApkPayload, PayloadGroup, read_apk

#: The only ABI a Space runs (`app/src/main/java/com/jupydroid/app/data/space/SpaceAbi.kt`).
ARM64 = "arm64-v8a"
_LIB_PREFIX = "lib/"


def native_library_groups(payload: ApkPayload) -> tuple[PayloadGroup, ...]:
    """Every group the APK stores native libraries under, in name order.

    ```
    [group.name for group in native_library_groups(read_apk(path))]  # -> ["lib/arm64-v8a"]
    ```
    """
    return tuple(
        sorted(
            (group for group in payload.groups() if group.name == "lib" or group.name.startswith(_LIB_PREFIX)),
            key=lambda group: group.name,
        ),
    )


def abi_of(group_name: str) -> str:
    """The ABI a native-library group names; `lib/arm64-v8a` -> `arm64-v8a`, a bare `lib` -> `""`.

    ```
    abi_of("lib/x86_64")  # -> "x86_64"
    ```
    """
    if group_name == "lib":
        return ""
    return group_name.removeprefix(_LIB_PREFIX)


def _foreign_abi_problem(payload: ApkPayload, group: PayloadGroup) -> str:
    files = ", ".join(entry.name for entry in payload.entries_under(f"{group.name}/"))
    return (
        f"{payload.path}: {group.name} carries native libraries ({files}); "
        f"expected {_LIB_PREFIX}{ARM64} alone, the one ABI a Space runs"
    )


def shipped_apk_problems(payload: ApkPayload) -> list[str]:
    """Every way the APK's native libraries are wrong for a Space: another ABI's, or none of arm64's."""
    groups = native_library_groups(payload)
    problems = [_foreign_abi_problem(payload, group) for group in groups if abi_of(group.name) != ARM64]
    if not any(group.name == f"{_LIB_PREFIX}{ARM64}" for group in groups):
        problems.append(
            f"{payload.path}: no {_LIB_PREFIX}{ARM64} native libraries; "
            "expected proot and its loader, the pair every Space execve's",
        )
    return problems


def report(payload: ApkPayload, problems: Sequence[str]) -> str:
    """What was read and what is wrong with it, as one printable block."""
    groups = native_library_groups(payload)
    rows = [
        f"apk: {payload.path}",
        f"apk_bytes: {payload.apk_bytes}",
        "native library groups: " + (", ".join(group.name for group in groups) or "none"),
        *(problems or [f"ok: the APK carries {_LIB_PREFIX}{ARM64} alone"]),
    ]
    return "\n".join(rows)


def main(argv: list[str] | None = None) -> int:
    """Exit 1 naming each problem; 0 when the APK carries arm64 alone."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("apk", type=pathlib.Path, help="a release APK to check")
    arguments = parser.parse_args(argv)
    try:
        payload = read_apk(arguments.apk)
    except ValueError as error:
        print(error)
        return 1
    problems = shipped_apk_problems(payload)
    print(report(payload, problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
