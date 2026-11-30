#!/usr/bin/env python3
"""The text a `uiautomator dump` shows for the first node whose text contains a label.

A driver that taps a code cell's field has to know the tap took: `focused="true"` is what the
tablet reports, but the emulator's Compose tree does not always carry it. Typing a probe character
and reading the field's text back proves the same thing on both, and a probe that lands nowhere is
harmless as long as it is not a notebook command-mode chord.

    python3 scripts/ui_node_text.py ui.xml 'display(Image(data=NOISE))'

Tests in ui_node_text_test.py.
"""

from __future__ import annotations

import pathlib
import sys
import xml.etree.ElementTree as ElementTree


def text_of(dump: str, label: str) -> str:
    """The `text` of the first node whose text or content description contains [label]."""
    root = ElementTree.fromstring(dump)
    for node in root.iter("node"):
        if label in node.get("text", "") or label in node.get("content-desc", ""):
            return node.get("text", "")
    raise LookupError(f"no node whose text or content-desc contains {label!r} in the dump")


def main(argv: list[str]) -> int:
    if len(argv) != 2:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <ui.xml> <label>")
    print(text_of(pathlib.Path(argv[0]).read_text(encoding="utf-8"), argv[1]))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
