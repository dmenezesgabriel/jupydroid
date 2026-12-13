#!/usr/bin/env python3
"""Refuses a release APK that ships weight nothing loads: another ABI's native libraries, a payload
set that is not one image and its glibc overlay for the ABI a Space runs, a compiled profile of the
libraries alone, or a dex and a resource table no R8 pass produced.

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

#: Where AGP packages the compiled baseline profile and its metadata, from the libraries' rules
#: and `app/src/main/baseline-prof.txt` (`VariantSources.getArtProfile`).
BASELINE_PROFILE = "assets/dexopt/baseline.prof"
BASELINE_PROFILE_METADATA = "assets/dexopt/baseline.profm"

#: What the compiled profile must occupy. A release that carried the libraries' rules alone
#: measured 9,231 B, and `profgen dumpProfile` read 8,070 rules over 380 classes with one app class
#: and no rule for the launch. The release with the app's own capture measured 12,975 B, its dump
#: 19,969 rules over 4,623 classes and 6,334 app rules. The floor sits between the two, so a release
#: whose `baseline-prof.txt` went missing falls back under it and fails here.
BASELINE_PROFILE_FLOOR_BYTES = 11_000

#: Where a Space's payload archives live. A Space gains exactly two on its first start, and they stay
#: two archives because they have two update semantics: the image is replaced when its own version
#: bumps, and the glibc overlay is extracted over a Space that keeps its image and its `apk add`s
#: (`app/src/main/java/com/jupydroid/app/data/space/SpaceImageInstaller.kt`,
#: `SpaceGnuImageInstaller.kt`, ADR-0166). Merging them would save 0.1% of the pair and make every
#: overlay bump rewrite the whole rootfs, which is why the set is pinned here and not merged.
SPACE_PAYLOAD_DIR = "assets/spaces/"
SPACE_PAYLOADS: tuple[tuple[str, str], ...] = (
    ("assets/spaces/base/rootfs-arm64-v8a.tzst", "the image a Space's rootfs is extracted from"),
    ("assets/spaces/gnu/gnu-arm64-v8a.tzst", "the glibc interpreter a Space's kernel runs on"),
)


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


def space_payloads(payload: ApkPayload) -> tuple[str, ...]:
    """The payload archives the APK stores under `assets/spaces/`, in name order.

    ```
    space_payloads(read_apk(path))[0]  # -> "assets/spaces/base/rootfs-arm64-v8a.tzst"
    ```
    """
    return tuple(entry.name for entry in payload.entries_under(SPACE_PAYLOAD_DIR))


def space_payload_problems(payload: ApkPayload) -> list[str]:
    """Every way the payload set is not one image and one glibc overlay, each named for the ABI a Space runs."""
    shipped = space_payloads(payload)
    expected = dict(SPACE_PAYLOADS)
    problems = [
        f"{payload.path}: {name} ships under {SPACE_PAYLOAD_DIR}; "
        f"expected exactly {', '.join(expected)} - one image and its glibc overlay per Space"
        for name in shipped
        if name not in expected
    ]
    problems.extend(
        f"{payload.path}: no {name} - {description}; expected it, one per Space"
        for name, description in expected.items()
        if name not in shipped
    )
    return problems


def baseline_profile_problems(payload: ApkPayload) -> list[str]:
    """Every way the compiled profile is not what the app's own capture weighs, in name order."""
    shipped = {entry.name: entry.stored_bytes for entry in payload.entries_under("assets/dexopt/")}
    problems = [
        f"{payload.path}: no {name} - {description}; expected the profile AGP compiles from the "
        "libraries' rules and app/src/main/baseline-prof.txt"
        for name, description in (
            (BASELINE_PROFILE, "the compiled profile ART reads at install"),
            (BASELINE_PROFILE_METADATA, "the metadata profgen transcodes the profile with"),
        )
        if name not in shipped
    ]
    measured = shipped.get(BASELINE_PROFILE, 0)
    if BASELINE_PROFILE in shipped and measured < BASELINE_PROFILE_FLOOR_BYTES:
        problems.append(
            f"{payload.path}: {BASELINE_PROFILE} is {measured:,} B; "
            f"expected at least {BASELINE_PROFILE_FLOOR_BYTES:,} B, what the app's own rules weigh - "
            "is app/src/main/baseline-prof.txt present (scripts/collect-baseline-profile.sh)?",
        )
    return problems


def shipped_apk_problems(payload: ApkPayload) -> list[str]:
    """Every way the APK's payload is wrong: another ABI's libraries, a payload set that is not a Space's
    pair, a dex and resources no R8 pass produced, or a profile of the libraries alone."""
    groups = native_library_groups(payload)
    problems = [_foreign_abi_problem(payload, group) for group in groups if abi_of(group.name) != ARM64]
    if not any(group.name == f"{_LIB_PREFIX}{ARM64}" for group in groups):
        problems.append(
            f"{payload.path}: no {_LIB_PREFIX}{ARM64} native libraries; "
            "expected proot and its loader, the pair every Space execve's",
        )
    problems.extend(space_payload_problems(payload))
    problems.extend(baseline_profile_problems(payload))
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
        "space payloads: " + (", ".join(space_payloads(payload)) or "none"),
        "baseline profile: " + _baseline_profile_reading(payload),
        *(
            problems
            or [
                f"ok: the APK carries {_LIB_PREFIX}{ARM64} alone, one image and one glibc overlay per Space, "
                "a profile of the app's own launch, a dex and resources inside their ceilings",
            ]
        ),
    ]
    return "\n".join(rows)


def _baseline_profile_reading(payload: ApkPayload) -> str:
    """The compiled profile's size beside its metadata's, or `none`."""
    shipped = {entry.name: entry.stored_bytes for entry in payload.entries_under("assets/dexopt/")}
    if not shipped:
        return "none"
    return ", ".join(f"{name.removeprefix('assets/dexopt/')} {size:,} B" for name, size in sorted(shipped.items()))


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
