#!/usr/bin/env python3
"""What an app process holds, read out of `dumpsys meminfo <package>`.

The summary is the platform's own attribution: `TOTAL PSS` and `TOTAL RSS` for the process, the
`App Summary` split (java heap, native heap, code, stack, graphics, private other, system), and the
`Objects` counts a retention question is answered from — `Activities`, `Views`, `AppContexts` and
`WebViews`, beside the binder and parcel counts. A count that grows across a cycle is the first
reading a leak owes; a heap dump needs a debuggable process and is not always available.

**A measurement, not a gate.** It reports what the process held and exits 0.

    adb shell dumpsys meminfo com.jupydroid.app > run-1/meminfo.txt
    python3 scripts/read_app_memory.py run-1/meminfo.txt run-2/meminfo.txt

Tests in read_app_memory_test.py.
"""

from __future__ import annotations

import dataclasses
import pathlib
import re
import sys
from statistics import median

_IDENTITY = re.compile(r"^\*\* MEMINFO in pid (\d+) \[([^\]]+)\] \*\*$", re.MULTILINE)
_TOTALS = re.compile(r"TOTAL PSS:\s*(\d+)\s+TOTAL RSS:\s*(\d+)\s+TOTAL SWAP PSS:\s*(\d+)")
_OBJECTS = re.compile(r"^\s*Objects\s*$", re.MULTILINE)
_VIEWS = re.compile(r"Views:\s*(\d+)\s+ViewRootImpl:\s*(\d+)")
_CONTEXTS = re.compile(r"AppContexts:\s*(\d+)\s+Activities:\s*(\d+)")
_ASSETS = re.compile(r"Assets:\s*(\d+)\s+AssetManagers:\s*(\d+)")
_BINDERS = re.compile(r"Local Binders:\s*(\d+)\s+Proxy Binders:\s*(\d+)")
_PARCELS = re.compile(r"Parcel memory:\s*(\d+)\s+Parcel count:\s*(\d+)")
_RECIPIENTS = re.compile(r"Death Recipients:\s*(\d+)\s+WebViews:\s*(\d+)")
_SUMMARY = {
    "java_heap_kb": "Java Heap",
    "native_heap_kb": "Native Heap",
    "code_kb": "Code",
    "stack_kb": "Stack",
    "graphics_kb": "Graphics",
    "private_other_kb": "Private Other",
    "system_kb": "System",
}


@dataclasses.dataclass(frozen=True)
class MemoryObjects:
    """The `Objects` counts a retention question reads, one run at a time."""

    views: int
    view_roots: int
    app_contexts: int
    activities: int
    assets: int
    asset_managers: int
    local_binders: int
    proxy_binders: int
    parcel_memory: int
    parcel_count: int
    death_recipients: int
    web_views: int


@dataclasses.dataclass(frozen=True)
class AppMemory:
    """One `dumpsys meminfo` reading: the process, its totals, its split and its objects."""

    package: str
    pid: int
    pss_kb: int
    rss_kb: int
    swap_pss_kb: int
    java_heap_kb: int
    native_heap_kb: int
    code_kb: int
    stack_kb: int
    graphics_kb: int
    private_other_kb: int
    system_kb: int
    objects: MemoryObjects


def _search(pattern: re.Pattern[str], text: str, name: str, shape: str) -> re.Match[str]:
    found = pattern.search(text)
    if found is None:
        raise ValueError(f"no {name} in the dumpsys meminfo output; expected {shape}; got {text[:200]!r}")
    return found


def _pair(pattern: re.Pattern[str], text: str, first: str, second: str) -> tuple[int, int]:
    found = _search(pattern, text, first, f"'{first}: <n>' beside '{second}: <n>'")
    return int(found.group(1)), int(found.group(2))


def _summary_kb(text: str, name: str) -> int:
    return int(
        _search(re.compile(rf"^\s*{re.escape(name)}:\s*(\d+)", re.MULTILINE), text, name, f"'{name}: <Kb>'").group(1)
    )


def _objects_of(text: str) -> MemoryObjects:
    _search(_OBJECTS, text, "Objects", "a section headed 'Objects'")
    views, view_roots = _pair(_VIEWS, text, "Views", "ViewRootImpl")
    contexts, activities = _pair(_CONTEXTS, text, "AppContexts", "Activities")
    assets, managers = _pair(_ASSETS, text, "Assets", "AssetManagers")
    binders, proxies = _pair(_BINDERS, text, "Local Binders", "Proxy Binders")
    parcel_memory, parcel_count = _pair(_PARCELS, text, "Parcel memory", "Parcel count")
    recipients, web_views = _pair(_RECIPIENTS, text, "Death Recipients", "WebViews")
    return MemoryObjects(
        views=views,
        view_roots=view_roots,
        app_contexts=contexts,
        activities=activities,
        assets=assets,
        asset_managers=managers,
        local_binders=binders,
        proxy_binders=proxies,
        parcel_memory=parcel_memory,
        parcel_count=parcel_count,
        death_recipients=recipients,
        web_views=web_views,
    )


def memory_of(output: str) -> AppMemory:
    """The reading in one `dumpsys meminfo <package>` output.

    ```
    memory_of(open("run-1/meminfo.txt").read()).pss_kb  # -> 85860
    ```
    """
    identity = _search(_IDENTITY, output, "process identity", "'** MEMINFO in pid <pid> [<package>] **'")
    totals = _search(_TOTALS, output, "TOTAL PSS", "'TOTAL PSS: <Kb> TOTAL RSS: <Kb> TOTAL SWAP PSS: <Kb>'")
    return AppMemory(
        package=identity.group(2),
        pid=int(identity.group(1)),
        pss_kb=int(totals.group(1)),
        rss_kb=int(totals.group(2)),
        swap_pss_kb=int(totals.group(3)),
        objects=_objects_of(output),
        **{field: _summary_kb(output, name) for field, name in _SUMMARY.items()},
    )


def report(runs: list[tuple[str, AppMemory]]) -> str:
    """A table of one reading per run, then the median of the totals when there is more than one."""
    headers = "run          pss_kb    rss_kb  java_kb  native_kb  code_kb  views  activities  contexts  web_views"
    rows = [headers]
    for label, memory in runs:
        rows.append(
            f"{label:<12} {memory.pss_kb:>8} {memory.rss_kb:>9} {memory.java_heap_kb:>8} "
            f"{memory.native_heap_kb:>9} {memory.code_kb:>8} {memory.objects.views:>6} "
            f"{memory.objects.activities:>10} {memory.objects.app_contexts:>9} {memory.objects.web_views:>9}"
        )
    if len(runs) > 1:
        pss = median(memory.pss_kb for _, memory in runs)
        rss = median(memory.rss_kb for _, memory in runs)
        rows.append(f"{'median':<12} {pss:>8.1f} {rss:>9.1f} {'':>8} {'':>9} {'':>8} {'':>6} {'':>10} {'':>9} {'':>9}")
    return "\n".join(rows)


def _label_of(path: pathlib.Path) -> str:
    return path.parent.name or path.stem


def main(argv: list[str]) -> int:
    if not argv:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <meminfo.txt> [<another> ...]")
    paths = [pathlib.Path(argument) for argument in argv]
    print(report([(_label_of(path), memory_of(path.read_text(encoding="utf-8"))) for path in paths]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
