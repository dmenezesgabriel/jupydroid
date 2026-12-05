#!/usr/bin/env python3
"""Every label a UI dump carries under a prefix, in reading order.

A node's accessible name is its `text` or `content-desc`, and a dump is a tree: "which labels match"
is a walk, "in what order" is the bounds box every node carries. Reading order is top-to-bottom then
left-to-right, which is the order a horizontal tab strip draws its tabs and a vertical list draws its
rows.

**A measurement helper, not a gate.** It prints the labels and exits 0, including when none match -
an empty tab strip is a reading too.

    adb shell uiautomator dump /sdcard/ui.xml
    adb exec-out cat /sdcard/ui.xml > ui.xml
    python3 scripts/read_ui_labels.py ui.xml "Tab: "

Tests in read_ui_labels_test.py.
"""

from __future__ import annotations

import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree

_BOUNDS = re.compile(r"^\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]$")


def bounds_of(box: str) -> tuple[int, int, int, int]:
    """A dump's `[x1,y1][x2,y2]` box as four numbers.

    ```
    bounds_of("[1686,189][1728,223]")  # -> (1686, 189, 1728, 223)
    ```
    """
    found = _BOUNDS.match(box)
    if found is None:
        raise ValueError(f"no bounds box in {box!r}; expected '[x1,y1][x2,y2]'")
    return tuple(int(group) for group in found.groups())  # type: ignore[return-value]


def _label_of(node: ElementTree.Element, prefix: str) -> str | None:
    """The node's own name under [prefix], text before content description; one per node."""
    for attribute in ("text", "content-desc"):
        value = node.get(attribute, "")
        if value.startswith(prefix):
            return value
    return None


def labels_of(dump: str, prefix: str) -> list[str]:
    """The labels starting with [prefix], top-to-bottom then left-to-right.

    ```
    labels_of(open("ui.xml").read(), "Tab: ")  # -> ["Tab: a.ipynb", "Tab: ~"]
    ```
    """
    root = ElementTree.fromstring(dump)
    found: list[tuple[int, int, str]] = []
    for node in root.iter("node"):
        label = _label_of(node, prefix)
        if label is None:
            continue
        left, top, _, _ = bounds_of(node.get("bounds", ""))
        found.append((top, left, label))
    found.sort(key=lambda entry: (entry[0], entry[1]))
    return [label for _, _, label in found]


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <ui.xml> <prefix>")
    path = pathlib.Path(argv[0])
    if not path.is_file():
        raise SystemExit(f"no UI dump at {path}; expected a uiautomator dump")
    for label in labels_of(path.read_text(encoding="utf-8"), argv[1]):
        print(label)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
