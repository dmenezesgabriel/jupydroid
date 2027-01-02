#!/usr/bin/env python3
"""Which Maestro flows no driver runs, and which drivers no tracked file names.

**Why this exists.** The flow suite carries hundreds of flows and hundreds of drivers, and a
basename count calls hundreds of live flows orphaned because drivers build their paths from a
prefix variable (`FLOWS="$ROOT/.maestro/text-output-url"` then `"$FLOWS-part1-open.yaml"`). This
census resolves those prefixes, loops, arrays and small helper calls before deciding a flow is
unreferenced, and names every driver whose filename no other tracked file mentions.

**A measurement, not a gate** (ADR-0122): nothing fails on its output. The numbers a retirement
commit quotes are this command's.

```sh
uv run --locked python scripts/read_flow_references.py
```

Tests in read_flow_references_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import re
import subprocess
import sys
from collections.abc import Sequence
from pathlib import Path
from typing import TextIO

from flow_reference_shell import prefix_covers, references_in
from git_environment import environment_without_git

REPO = Path(__file__).resolve().parent.parent

FLOW_SUFFIXES = (".yaml", ".yml")


@dataclasses.dataclass(frozen=True)
class Census:
    """Tracked flows and drivers, with the orphans each half of the census found."""

    flows: tuple[str, ...]
    orphaned_flows: tuple[str, ...]
    drivers: tuple[str, ...]
    unreferenced_drivers: tuple[str, ...]


def orphaned_flows(flow_stems: Sequence[str], driver_sources: Sequence[str]) -> list[str]:
    """The sorted flow stems no source runs, exactly or through a boundary prefix."""
    references = [references_in(source) for source in driver_sources]
    exact = {stem for reference in references for stem in reference.exact}
    prefixes = {prefix for reference in references for prefix in reference.prefixes}
    return [
        stem
        for stem in sorted(flow_stems)
        if stem not in exact and not any(prefix_covers(stem, prefix) for prefix in prefixes)
    ]


def tracked_flow_files(root: Path) -> list[Path]:
    """Every tracked top-level `.maestro/*.yaml` or `*.yml` file, relative to [root]."""
    listing = _tracked_paths(root, ".maestro")
    return [
        path
        for path in listing
        if len(path.parts) == 2 and path.suffix in FLOW_SUFFIXES and path.parent == Path(".maestro")
    ]


def tracked_driver_files(root: Path) -> list[Path]:
    """Every tracked `scripts/*-driver.sh`, relative to [root]."""
    return [
        path
        for path in _tracked_paths(root, "scripts")
        if path.parent == Path("scripts") and path.name.endswith("-driver.sh")
    ]


def census_in(root: Path) -> Census:
    """The flow and driver reference census for the tracked tree at [root]."""
    flow_paths = tracked_flow_files(root)
    driver_paths = tracked_driver_files(root)
    flows = tuple(sorted({path.stem for path in flow_paths}))
    drivers = tuple(path.as_posix() for path in driver_paths)
    sources = [_read_text(root / path) for path in driver_paths]
    orphans = tuple(orphaned_flows(flows, sources))
    referenced = _drivers_named_by_tracked_files(root, driver_paths)
    unreferenced = tuple(driver for driver in drivers if driver not in referenced)
    return Census(flows, orphans, drivers, unreferenced)


def render(census: Census) -> str:
    """The printable census: summary counts, then every orphaned flow and unreferenced driver."""
    referenced_drivers = len(census.drivers) - len(census.unreferenced_drivers)
    rows = [
        "flow references",
        f"flows: {len(census.flows)}",
        f"run by a driver: {len(census.flows) - len(census.orphaned_flows)}",
        f"orphaned flows: {len(census.orphaned_flows)}",
        *(f"  .maestro/{stem}.yaml" for stem in census.orphaned_flows),
        "",
        f"drivers: {len(census.drivers)}",
        f"referenced drivers: {referenced_drivers}",
        f"unreferenced drivers: {len(census.unreferenced_drivers)}",
        *(f"  {driver}" for driver in census.unreferenced_drivers),
    ]
    return "\n".join(rows) + "\n"


def run(root: Path, out: TextIO, errors: TextIO) -> int:
    """Print the tracked census for [root], refusing a tree with no flows or no drivers."""
    flows = tracked_flow_files(root)
    drivers = tracked_driver_files(root)
    if not flows:
        errors.write(f"no flows under {root}; expected tracked .maestro/*.yaml or *.yml files\n")
        return 1
    if not drivers:
        errors.write(f"no drivers under {root}; expected tracked scripts/*-driver.sh files\n")
        return 1
    try:
        census = census_in(root)
    except (OSError, ValueError) as failure:
        errors.write(f"{failure}\n")
        return 1
    out.write(render(census))
    return 0


def main(arguments: Sequence[str] | None = None) -> int:
    """Run the census from the command line."""
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", type=Path, default=REPO, help="repository root (default: this checkout)")
    parsed = parser.parse_args(arguments)
    return run(parsed.repo, sys.stdout, sys.stderr)


def _tracked_paths(root: Path, prefix: str) -> list[Path]:
    listing = subprocess.run(
        ["git", "ls-files", "-z", prefix],
        cwd=root,
        capture_output=True,
        text=True,
        check=True,
        env=environment_without_git(),
    )
    names = [name for name in listing.stdout.split("\0") if name]
    return sorted(Path(name) for name in names)


def _drivers_named_by_tracked_files(root: Path, drivers: Sequence[Path]) -> set[str]:
    names = {path.name: path.as_posix() for path in drivers}
    if not names:
        return set()
    pattern = re.compile(r"[A-Za-z0-9_.-]*-driver\.sh")
    referenced: set[str] = set()
    for path in _tracked_paths(root, "."):
        text = _read_text(root / path)
        for match in pattern.findall(text):
            if match != path.name and match in names:
                referenced.add(names[match])
    return referenced


def _read_text(path: Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except OSError, UnicodeDecodeError:
        return ""


if __name__ == "__main__":
    raise SystemExit(main())
