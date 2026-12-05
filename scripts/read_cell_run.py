#!/usr/bin/env python3
"""When the notebook cell that printed an output ran, read from its first line.

A notebook keeps the output of its last execution, so the next cycle opens it holding the previous
cycle's numbers: reading a fresh output from the same cell needs a value the new run changes. The
cell prints `RUN-AT <epoch>` before doing its work, and the driver requires that epoch to be at or
after the moment it pressed Ctrl+Enter, so a saved output can never stand for the new run.

    python3 scripts/read_cell_run.py cell.txt
    # -> 1764543600

Tests in read_cell_run_test.py.
"""

from __future__ import annotations

import pathlib
import sys

MARKER = "RUN-AT "


def run_at_of(text: str) -> int:
    """The epoch on the last marker line, so an older output kept above the new one cannot win.

    ```
    run_at_of("RUN-AT 1764543600\\\\nSPACE-API {...}")  # -> 1764543600
    ```
    """
    epochs = []
    for line in text.splitlines():
        if not line.startswith(MARKER):
            continue
        value = line[len(MARKER) :].strip()
        if not value.isdigit():
            raise ValueError(f"the RUN-AT line {line!r} has no epoch; expected '{MARKER}<seconds-since-epoch>'")
        epochs.append(int(value))
    if not epochs:
        raise ValueError(f"no line starts with {MARKER!r} in the cell output; expected '{MARKER}<seconds-since-epoch>'")
    return epochs[-1]


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <cell-output>")
    print(run_at_of(pathlib.Path(arguments[0]).read_text(encoding="utf-8")))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
