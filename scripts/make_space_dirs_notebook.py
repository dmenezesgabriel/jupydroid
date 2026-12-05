#!/usr/bin/env python3
"""Writes the notebook fixture a footprint run opens to measure a Space's own directories.

The installed release is not debuggable, so the tree is read from inside the Space: one cell runs
`du -sk` over every top-level directory (`/proc`, `/dev` and `/sys` are bound and skipped; `/home`
is replaced by the workspace itself so nothing is counted twice) and prints the count, the raw
readings and an end marker. `read_space_dirs.py` parses that output and puts the app's diskstats
split beside it.

The source is seeded with a count and an end marker because the app draws a text output whole only
up to 30 lines: a longer output is cut, and the reader can then say so instead of under-reading.

    python3 scripts/make_space_dirs_notebook.py
    python3 scripts/make_space_dirs_notebook.py /tmp/other.ipynb

Tests in make_space_dirs_notebook_test.py.
"""

from __future__ import annotations

import json
import pathlib
import sys

FIXTURE_PATH = pathlib.Path(__file__).resolve().parent.parent / ".maestro" / "fixtures" / "space-dirs.ipynb"
TITLE = "Space Directories"


def cell_source() -> str:
    """The one cell's source: the count, `du`'s own output, and the end marker."""
    return (
        "# space-dirs: every top-level directory, measured with du\n"
        "import os\n"
        "import subprocess\n"
        "\n"
        'SKIP = ("proc", "dev", "sys")\n'
        'paths = [f"/{name}" for name in sorted(os.listdir("/")) if name not in SKIP]\n'
        'if "/home" in paths:\n'
        '    paths.remove("/home")\n'
        '    paths += [f"/home/{name}" for name in sorted(os.listdir("/home"))]\n'
        'print(f"SPACE-DIRS {len(paths)}")\n'
        'print(subprocess.run(["du", "-sk", *paths], capture_output=True, text=True).stdout, end="")\n'
        'print("SPACE-DIRS-END")\n'
    )


def notebook() -> dict[str, object]:
    """The notebook as nbformat 4.5, with the title metadata the app itself writes."""
    return {
        "cells": [
            {
                "cell_type": "code",
                "execution_count": None,
                "id": "space-dirs",
                "metadata": {},
                "outputs": [],
                "source": cell_source().splitlines(keepends=True),
            }
        ],
        "metadata": {
            "kernelspec": {"name": "python3", "display_name": "Python 3", "language": "python"},
            "jupydroid": {"title": TITLE, "updated_at": "2026-11-30T12:00:00Z"},
        },
        "nbformat": 4,
        "nbformat_minor": 5,
    }


def notebook_bytes() -> bytes:
    """The canonical fixture bytes: the generator's one output, one newline at the end."""
    return (json.dumps(notebook(), indent=1, ensure_ascii=False) + "\n").encode("utf-8")


def main(argv: list[str]) -> int:
    if len(argv) > 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} [<path>]")
    path = pathlib.Path(argv[0]) if argv else FIXTURE_PATH
    path.write_bytes(notebook_bytes())
    print(f"wrote {path} ({path.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
