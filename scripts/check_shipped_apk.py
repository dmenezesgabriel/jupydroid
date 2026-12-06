#!/usr/bin/env python3
"""Refuses a release APK that ships weight nothing loads: another ABI's native libraries, or a dex
and a resource table no R8 pass produced.

`SpaceAbi` lists arm64-v8a alone: Android's seccomp filter is per-architecture and its x86_64
policy kills musl's libc startup, so no Space can run on another device however the APK is built
(`app/src/main/java/com/jupydroid/app/data/space/SpaceAbi.kt`, ADR-0003). A library for another
ABI is weight nothing on this product ever loads, and `libzstd-jni` publishes all three beside
arm64's.

The release dex is R8's: `app/build.gradle.kts` minifies the release and shrinks its resources, and
the ceiling below is what that pass produces with headroom for ordinary dependency growth. A release
built with `isMinifyEnabled = false` measured 54,626,916 B of dex, which this refuses on sight.

**A gate, not a measurement**: it exits 1 naming each problem and 0 when the APK carries arm64
alone, a dex and resources inside their ceilings. It reads the APK's own zip table, through
`read_apk_payload.py`.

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

#: What the release's dex may occupy. `isMinifyEnabled = false` measured 54,626,916 B in four files;
#: R8's shrunk output under `app/proguard-rules.pro` measured 6,631,284 B in one. The ceiling leaves a
#: real feature's worth of growth room while a release whose R8 pass was turned off fails here.
DEX_CEILING_BYTES = 20_000_000

#: What the release's resource table may occupy, `res/` and `resources.arsc` together. Unshrunk, the
#: APK measured 885,746 B; `isShrinkResources = true` measured 495,330 B, and the ceiling sits between
#: the two, so it is the unshrunk state it refuses.
RES_CEILING_BYTES = 700_000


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


def group_bytes(payload: ApkPayload, group_name: str) -> int:
    """What every entry of one payload group occupies; `0` when the APK carries none of it.

    ```
    group_bytes(read_apk(path), "dex")  # -> 54626916
    ```
    """
    return sum(group.stored_bytes for group in payload.groups() if group.name == group_name)


def dex_over_ceiling_problems(payload: ApkPayload, ceiling: int = DEX_CEILING_BYTES) -> list[str]:
    """Every way the APK's dex is not what an R8 pass produced: absent, or past its ceiling."""
    measured = group_bytes(payload, "dex")
    if measured == 0:
        return [f"{payload.path}: carries no classes.dex; expected a minified dex of at most {ceiling:,} B"]
    if measured <= ceiling:
        return []
    return [
        f"{payload.path}: the dex group is {measured:,} B; "
        f"expected at most {ceiling:,} B, what a release whose R8 pass ran measures - is `isMinifyEnabled` on?",
    ]


def resources_over_ceiling_problems(payload: ApkPayload, ceiling: int = RES_CEILING_BYTES) -> list[str]:
    """The APK's resource bytes past their ceiling, empty when they fit."""
    measured = group_bytes(payload, "res")
    if measured <= ceiling:
        return []
    return [
        f"{payload.path}: the res group is {measured:,} B; expected at most {ceiling:,} B, "
        "what a release whose resources were shrunk measures - is `isShrinkResources` on?",
    ]


def _foreign_abi_problem(payload: ApkPayload, group: PayloadGroup) -> str:
    files = ", ".join(entry.name for entry in payload.entries_under(f"{group.name}/"))
    return (
        f"{payload.path}: {group.name} carries native libraries ({files}); "
        f"expected {_LIB_PREFIX}{ARM64} alone, the one ABI a Space runs"
    )


def shipped_apk_problems(payload: ApkPayload) -> list[str]:
    """Every way the APK's payload is wrong: another ABI's libraries, or a dex and resources no R8 pass produced."""
    groups = native_library_groups(payload)
    problems = [_foreign_abi_problem(payload, group) for group in groups if abi_of(group.name) != ARM64]
    if not any(group.name == f"{_LIB_PREFIX}{ARM64}" for group in groups):
        problems.append(
            f"{payload.path}: no {_LIB_PREFIX}{ARM64} native libraries; "
            "expected proot and its loader, the pair every Space execve's",
        )
    problems.extend(dex_over_ceiling_problems(payload))
    problems.extend(resources_over_ceiling_problems(payload))
    return problems


def report(payload: ApkPayload, problems: Sequence[str]) -> str:
    """What was read and what is wrong with it, as one printable block."""
    groups = native_library_groups(payload)
    dex_bytes = group_bytes(payload, "dex")
    res_bytes = group_bytes(payload, "res")
    rows = [
        f"apk: {payload.path}",
        f"apk_bytes: {payload.apk_bytes}",
        f"dex: {dex_bytes:,} B of {DEX_CEILING_BYTES:,} B",
        f"res: {res_bytes:,} B of {RES_CEILING_BYTES:,} B",
        "native library groups: " + (", ".join(group.name for group in groups) or "none"),
        *(problems or [f"ok: the APK carries {_LIB_PREFIX}{ARM64} alone, a dex and resources inside their ceilings"]),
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
