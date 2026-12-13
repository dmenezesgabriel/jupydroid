#!/usr/bin/env python3
"""Working Agreement (AGENTS.md, rule 6): no Kotlin file may exceed 500 lines.

A line is a physical line, and the count the gate reports is the one `wc -l` answers for every
file this tree can hold - `.editorconfig` sets `insert_final_newline = true`, so a file's last
line is terminated. The count this replaces skipped blank lines with `awk 'NF'`, so the six files
the rule named read 529, 513, 512, 511, 503 and 502 physical lines against 477, 496, 476, 488, 500
and 483 non-blank and every one of them passed (ADR-0238).

**A gate, not a measurement.** The hook runs it over the staged Kotlin files the commit touches,
and the working agreement's whole-tree proof is the same number asked of a shell:

    find app/src -name '*.kt' -exec wc -l {} + | awk '$1>500 && $2!="total"'

Usage:

    scripts/check_file_line_length.py app/src/main/java/com/jupydroid/app/MainActivity.kt

Tests in check_file_line_length_test.py.
"""

from __future__ import annotations

import pathlib
import sys
from collections.abc import Iterable

#: The rule's number, in the one place the gate and the message read it from.
MAXIMUM_LINES = 500


def physical_line_count(data: bytes) -> int:
    """Every line of `data`, blank ones included, the last counted whether or not it is terminated.

    physical_line_count(b"a\\n\\nb\\n")   # 3
    """
    return data.count(b"\n") + (0 if data.endswith(b"\n") or not data else 1)


def offences(paths: Iterable[str]) -> list[str]:
    """One message per file over the limit, with its count and the limit; empty when none is.

    offences(["app/src/main/java/com/jupydroid/app/MainActivity.kt"])   # []
    """
    messages = []
    for path in paths:
        file = pathlib.Path(path)
        if not file.is_file():
            continue
        found = physical_line_count(file.read_bytes())
        if found > MAXIMUM_LINES:
            messages.append(
                f"check-file-line-length: {path} has {found} physical lines (limit {MAXIMUM_LINES}); split it.",
            )
    return messages


def main(argv: list[str]) -> int:
    """Exit 1 naming each file over the limit; 0 when every named file is within it.

    main(["app/src/main/java/com/jupydroid/app/MainActivity.kt"])   # 0
    """
    messages = offences(argv)
    for message in messages:
        print(message, file=sys.stderr)
    return 1 if messages else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
