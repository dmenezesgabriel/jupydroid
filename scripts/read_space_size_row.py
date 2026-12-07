#!/usr/bin/env python3
"""A Space's home row weighed against its own tree, read out of a `uiautomator dump`.

The row's id line ends in the size the `SpaceSizes` port read, phrased by
`app/src/main/java/com/jupydroid/app/ui/ByteSizeText.kt` - `base · Yesterday · 955.8 MB`
(`app/src/main/java/com/jupydroid/app/ui/spaces/SpaceMetaLine.kt`). This reads that line out of a
dump and holds it to the bytes the disk sums to, **to the precision the label shows**: a label with
one decimal stands for its own value ± half of that last digit, so a tree the port would phrase as
that label is the only tree the row can be describing, and no second copy of the formatter has to
stay in step with the app's (ADR-0204).

The bytes are the caller's - a driver sums the regular files under `files/spaces/<id>` through
`run-as`, which is the port's own rule: apparent `st_size` over regular files, a link never
followed.

```
python3 scripts/read_space_size_row.py --dump home.xml --space base --bytes 1002268826
python3 scripts/read_space_size_row.py --dump home.xml --space base     # the row alone
```

Exits 0 when the row reads the tree, 1 with the refusal naming both figures otherwise. Tests in
read_space_size_row_test.py.
"""

from __future__ import annotations

import argparse
import dataclasses
import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree
from decimal import ROUND_CEILING, ROUND_FLOOR, Decimal

#: What separates the three facts a row's id line carries, as `SpaceMetaLine.kt` writes them.
SEPARATOR = " · "
#: The units `byteSizeText` phrases a size in, and the bytes each counts.
UNITS = {"B": 1, "KB": 1024, "MB": 1024**2, "GB": 1024**3, "TB": 1024**4}
#: A size as the formatter writes it: whole bytes under 1 KB, then one decimal of the last unit.
SIZE = re.compile(r"^(?P<value>\d+(?:\.\d+)?) (?P<unit>B|KB|MB|GB|TB)$")


@dataclasses.dataclass(frozen=True)
class RowSize:
    """One Space's row: the id line a person reads and the size label at its end."""

    space_id: str
    meta_line: str
    label: str


def label_window(label: str) -> tuple[int, int]:
    """The bytes [label] stands for, inclusive: its value ± half of its last digit.

    ```
    label_window("1.0 GB")   # (1020054732, 1127428916)
    label_window("512 B")    # (512, 512), whole bytes carrying no fraction
    ```
    """
    match = SIZE.match(label)
    if match is None:
        raise ValueError(f"'{label}' is not a size; expected '<value> B|KB|MB|GB|TB', e.g. '955.8 MB'")
    centre = Decimal(match["value"]) * UNITS[match["unit"]]
    if match["unit"] == "B":
        return (int(centre), int(centre))
    half = Decimal(UNITS[match["unit"]]) / 20
    low = (centre - half).to_integral_value(rounding=ROUND_FLOOR)
    high = (centre + half).to_integral_value(rounding=ROUND_CEILING)
    return (int(low), int(high))


def label_bytes(label: str) -> int:
    """The bytes [label] reads as, its window's midpoint - the figure the formatter rounded to it."""
    low, high = label_window(label)
    return (low + high) // 2


def row_size(dump_xml: str, space_id: str) -> RowSize:
    """[space_id]'s row out of a dump, its id line carrying the size last.

    ```
    row_size(dump, "base").label   # "955.8 MB"
    ```
    """
    texts = [node.get("text", "") for node in ElementTree.fromstring(dump_xml).iter("node")]
    prefix = space_id + SEPARATOR
    id_lines = [text for text in texts if text.startswith(prefix)]
    if not id_lines:
        found = ", ".join(f"'{text}'" for text in texts if SEPARATOR in text) or "none"
        raise ValueError(
            f"no row for Space '{space_id}' in the dump; expected a line starting '{prefix}', found {found}"
        )
    meta_line = id_lines[0]
    label = meta_line.rpartition(SEPARATOR)[2]
    if SIZE.match(label) is None:
        raise ValueError(
            f"the row '{meta_line}' carries no size; expected '<id> · <age> · <size>' with a size like '955.8 MB'"
        )
    return RowSize(space_id, meta_line, label)


def refusal(row: RowSize, actual_bytes: int) -> str | None:
    """Why [row] is not the reading of [actual_bytes]'s tree, or `None` when it is.

    ```
    refusal(row_size(dump, "base"), 1002268826)   # None: the tree rounds to "955.8 MB"
    ```
    """
    low, high = label_window(row.label)
    if low <= actual_bytes <= high:
        return None
    return f"the row reads '{row.label}' ({low}-{high} B) but the tree is {actual_bytes} B, outside it"


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dump", required=True, type=pathlib.Path, help="a uiautomator dump of the home")
    parser.add_argument("--space", default="base", help="the Space whose row to read (default: base)")
    parser.add_argument("--bytes", type=int, help="the bytes the Space's tree sums to, to hold the row to")
    arguments = parser.parse_args(argv[1:])
    try:
        row = row_size(arguments.dump.read_text(), arguments.space)
        sentence = None if arguments.bytes is None else refusal(row, arguments.bytes)
    except (OSError, ValueError) as error:
        print(error, file=sys.stderr)
        return 1
    if sentence is not None:
        print(sentence, file=sys.stderr)
        return 1
    low, high = label_window(row.label)
    if arguments.bytes is None:
        print(f"{row.meta_line}: the row stands for {low}-{high} B")
        return 0
    print(f"{row.meta_line}: the tree is {arguments.bytes} B, inside {low}-{high}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
