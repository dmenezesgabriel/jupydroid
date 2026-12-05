#!/usr/bin/env python3
"""The text a `uiautomator dump` shows for the first node whose text contains a label.

A driver that taps a code cell's field has to know the tap took: `focused="true"` is what the
tablet reports, but the emulator's Compose tree does not always carry it. Typing a probe character
and reading the field's text back proves the same thing on both, and a probe that lands nowhere is
harmless as long as it is not a notebook command-mode chord. With `--text-view` the read is the
cell's printed output rather than the `EditText` source that printed it.

    python3 scripts/ui_node_text.py ui.xml 'display(Image(data=NOISE))'
    python3 scripts/ui_node_text.py ui.xml 'SPACE-DIRS-END' --text-view

Tests in ui_node_text_test.py.
"""

from __future__ import annotations

import pathlib
import sys
import xml.etree.ElementTree as ElementTree

_TEXT_VIEW = "android.widget.TextView"


def text_of(dump: str, label: str, *, text_view_only: bool = False) -> str:
    """The `text` of the first node whose text or content description contains [label].

    With [text_view_only], an `EditText` carrying the same source is skipped, so a cell's printed
    output is read instead of the source that printed it.
    """
    root = ElementTree.fromstring(dump)
    for node in root.iter("node"):
        if text_view_only and node.get("class") != _TEXT_VIEW:
            continue
        if label in node.get("text", "") or label in node.get("content-desc", ""):
            return node.get("text", "")
    raise LookupError(f"no node whose text or content-desc contains {label!r} in the dump")


def main(argv: list[str]) -> int:
    flags = {argument for argument in argv if argument.startswith("--")}
    positional = [argument for argument in argv if not argument.startswith("--")]
    if len(positional) != 2 or flags - {"--text-view"}:
        raise SystemExit(f"usage: {pathlib.Path(sys.argv[0]).name} <ui.xml> <label> [--text-view]")
    print(
        text_of(
            pathlib.Path(positional[0]).read_text(encoding="utf-8"),
            positional[1],
            text_view_only="--text-view" in flags,
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
