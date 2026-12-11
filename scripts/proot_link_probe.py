#!/usr/bin/env python3
"""What a proot variant leaves in a guest directory once a hard link is faked.

The device half is `scripts/proot-link-probe.sh`, pushed by `scripts/proot-bench-setup.sh`
beside the variants under `/data/local/tmp/pb`; nothing here touches the app's Spaces or
sign-ins. `--link2symlink` replaces a link with a symlink to an intermediate file, and that
intermediate is what a guest listing shows and what a tool that hard links a tree entry by
entry meets - `cp -al`, uv linking wheels out of its cache.

    python3 scripts/proot_link_probe.py shipped after

Exits 0 when every variant shows the member alone, lets `cp -al` copy the tree, and links 1200
files of one name; 1 otherwise. The record says where the backing files live, so the two
layouts read apart: beside each member, or in the root's one `PROOT_L2S_DIR`.

Tests in `scripts/proot_link_probe_test.py`.
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from collections.abc import Callable, Sequence
from dataclasses import dataclass

PROBE_SCRIPT = "sh /data/local/tmp/pb/link-probe.sh"

RUNNER = Callable[[str], str]

READINGS = (
    "LN_ENTRIES",
    "LN_NOISE",
    "CP_AL_RC",
    "DIRECT_RC",
    "DIRECT_ADDED",
    "LINKS_CREATED",
    "LINKS_TOTAL",
    "L2S_FILES",
    "L2S_ROOT_FILES",
    "NLINK",
)


class ProbeFailed(Exception):
    """The device half printed no reading: it failed, or wrote a line this parser does not know."""


@dataclass(frozen=True)
class LinkRun:
    ln_entries: int
    ln_noise: int
    cp_al_rc: int
    direct_rc: int
    direct_added: int
    links_created: int
    links_total: int
    l2s_files: int
    l2s_root_files: int
    nlink: int


def _whole(token: str, line: str, name: str) -> int:
    try:
        value = int(token)
    except ValueError as error:
        raise ProbeFailed(f"expected an integer after {name}; got {line!r}") from error
    if value < 0:
        raise ProbeFailed(f"{name} is a count and cannot be {value}; got {line!r}")
    return value


def parse_probe(text: str) -> LinkRun:
    """Reads the device half's record into one run.

    `parse_probe("LN_ENTRIES 4\\nLN_NOISE 2\\n...\\nEND\\n")` is a guest directory holding, beside
    the two names a person linked, the two files the extension put behind them.
    """
    readings: dict[str, int] = {}
    ended = False
    for line in text.splitlines():
        parts = line.split()
        if not parts:
            continue
        if parts[0] == "END":
            ended = True
            continue
        if parts[0] not in READINGS:
            raise ProbeFailed(f"expected one of {', '.join(READINGS)} or END; got {line!r}")
        if len(parts) != 2:
            raise ProbeFailed(f"expected '{parts[0]} <value>'; got {line!r}")
        readings[parts[0]] = _whole(parts[1], line, parts[0])
    if not ended:
        raise ProbeFailed(f"the probe stopped before END; got {text!r}")
    missing = [name for name in READINGS if name not in readings]
    if missing:
        raise ProbeFailed(f"the record is missing {', '.join(missing)}; got {text!r}")
    run = LinkRun(
        ln_entries=readings["LN_ENTRIES"],
        ln_noise=readings["LN_NOISE"],
        cp_al_rc=readings["CP_AL_RC"],
        direct_rc=readings["DIRECT_RC"],
        direct_added=readings["DIRECT_ADDED"],
        links_created=readings["LINKS_CREATED"],
        links_total=readings["LINKS_TOTAL"],
        l2s_files=readings["L2S_FILES"],
        l2s_root_files=readings["L2S_ROOT_FILES"],
        nlink=readings["NLINK"],
    )
    if run.ln_noise > run.ln_entries:
        raise ProbeFailed(f"LN_NOISE {run.ln_noise} cannot exceed LN_ENTRIES {run.ln_entries}")
    if run.links_created > run.links_total:
        raise ProbeFailed(f"LINKS_CREATED {run.links_created} cannot exceed LINKS_TOTAL {run.links_total}")
    return run


def verdict(run: LinkRun) -> list[str]:
    """What this run fails, in the words the commit body keeps; empty when the layout holds."""
    failures: list[str] = []
    if run.ln_entries != 2 or run.ln_noise != 0:
        failures.append(
            f"the listing shows {run.ln_entries} entries for the two names linked, {run.ln_noise} of them "
            "the file behind a faked link; expected 2 and 0"
        )
    if run.cp_al_rc != 0:
        failures.append(f"`cp -al` answered {run.cp_al_rc}; expected 0")
    if run.l2s_root_files > 0 and (run.direct_rc != 0 or run.direct_added != 0):
        failures.append(
            f"linking a backing file answered {run.direct_rc} and added {run.direct_added} files to the "
            "Space's one directory; expected 0 and 0 - it is that member's group, not a new one"
        )
    if run.links_created != run.links_total:
        failures.append(f"{run.links_created} of {run.links_total} names linked; expected every one")
    if run.l2s_root_files != run.l2s_files or run.l2s_files == 0:
        failures.append(
            f"{run.l2s_files - run.l2s_root_files} of {run.l2s_files} l2s files sit outside the root's one "
            "directory; expected them all under .l2s"
        )
    return failures


@dataclass(frozen=True)
class DeviceRunner:
    """Runs the probe for one variant on the tablet through the pushed script."""

    serial: str
    adb: str = "adb"

    def __call__(self, variant: str) -> str:
        result = subprocess.run(
            [self.adb, "-s", self.serial, "shell", PROBE_SCRIPT, variant],
            check=False,
            capture_output=True,
            text=True,
        )
        if result.returncode != 0:
            raise ProbeFailed(f"{variant} failed: {result.stdout.strip()} {result.stderr.strip()}")
        return result.stdout


HEADER = (
    "variant\tln_entries\tln_noise\tcp_al_rc\tdirect_rc\tdirect_added\tlinks_created\tlinks_total\t"
    "l2s_files\tl2s_root_files\tnlink"
)


def row(variant: str, run: LinkRun) -> str:
    return "\t".join(
        str(value)
        for value in (
            variant,
            run.ln_entries,
            run.ln_noise,
            run.cp_al_rc,
            run.direct_rc,
            run.direct_added,
            run.links_created,
            run.links_total,
            run.l2s_files,
            run.l2s_root_files,
            run.nlink,
        )
    )


def main(argv: Sequence[str], runner: RUNNER | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0] if __doc__ else "")
    parser.add_argument("variants", nargs="+", help="variant directories under /data/local/tmp/pb/v")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", ""))
    arguments = parser.parse_args(argv)
    if runner is None:
        if not arguments.serial:
            parser.error("name the tablet with --serial or ANDROID_SERIAL; two devices are often attached")
        runner = DeviceRunner(arguments.serial)
    failed = 0
    print(HEADER)
    for variant in arguments.variants:
        run = parse_probe(runner(variant))
        print(row(variant, run))
        for failure in verdict(run):
            failed = 1
            print(f"{variant}: {failure}", file=sys.stderr)
    return failed


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
