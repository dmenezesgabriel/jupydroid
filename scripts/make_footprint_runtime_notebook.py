#!/usr/bin/env python3
"""Writes the notebook fixture a runtime footprint cycle opens and runs.

The cycle's kernel starts on its first execution, not on the notebook's open, so the fixture is one
trivial cell: focusing it and pressing Ctrl+Enter brings the kernel and the language server up, and
the driver waits for the cell's printed marker before it settles. The source carries the marker in
a comment too, so the driver can find the cell before it has run.

    python3 scripts/make_footprint_runtime_notebook.py
    python3 scripts/make_footprint_runtime_notebook.py /tmp/other.ipynb

The `du`-printing half of the runtime's growth is a later measurement's cell; this one exists to
start the runtime and to change nothing on disk.

Tests in make_footprint_runtime_notebook_test.py.
"""

from __future__ import annotations

import json
import pathlib
import sys

FIXTURE_PATH = pathlib.Path(__file__).resolve().parent.parent / ".maestro" / "fixtures" / "footprint-runtime.ipynb"
TITLE = "Footprint Runtime"
MARKER = "footprint-runtime"


def cell_source() -> str:
    """The one cell's source: a comment the driver taps, and the marker it waits for in the output."""
    return f'# {MARKER}: starts the kernel for the idle reading\nprint("{MARKER}")\n'


def notebook() -> dict[str, object]:
    """The notebook as nbformat 4.5, with the title metadata the app itself writes."""
    return {
        "cells": [
            {
                "cell_type": "code",
                "execution_count": None,
                "id": MARKER,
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
