#!/usr/bin/env python3
"""Where to tap a node a `uiautomator dump` names, so a driver can drive the app with `input tap`.

A person finds "Open" on the Spaces card and taps it; adb needs the centre of that node's bounds.
This reads the dump, finds the first node whose `text` or `content-desc` contains the label, and
prints `x y` for `adb shell input tap x y`.

A disabled node is skipped with `--enabled`, an unfocused one with `--focused`, and one whose
centre is outside the window with `--on-screen`. The last is not a nicety: a `LazyColumn` keeps a
cell just past the fold composed, so a tap aimed at it lands on the bar or the edge instead of the
field, and a driver that types after such a tap is typing into whatever has focus.

`--id` matches the node's `resource-id` exactly instead of its text or content description. That is
the only reliable way to a Compose `testTag`-carrying control whose label another node shares: the
launcher's `Terminal` card is named the same as a terminal tab's title.

**A measurement helper, not a gate.** It prints the centre and exits 0, or exits 1 with the label
it could not find.

    adb shell uiautomator dump /sdcard/ui.xml
    adb exec-out cat /sdcard/ui.xml > ui.xml
    python3 scripts/ui_node_center.py ui.xml "Open Base (base)" --enabled
    python3 scripts/ui_node_center.py ui.xml "launcher-card-NEW_TERMINAL" --id

Tests in ui_node_center_test.py.
"""

from __future__ import annotations

import pathlib
import re
import sys
import xml.etree.ElementTree as ElementTree

_BOUNDS = re.compile(r"^\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]$")
_FLAGS = {"--enabled", "--focused", "--on-screen", "--text-view", "--last", "--id"}
_TEXT_VIEW = "android.widget.TextView"


def bounds_of(bounds: str) -> tuple[int, int, int, int]:
    """A dump's `[x1,y1][x2,y2]` box as four numbers.

    ```
    bounds_of("[1686,189][1728,223]")  # -> (1686, 189, 1728, 223)
    ```
    """
    found = _BOUNDS.match(bounds)
    if found is None:
        raise ValueError(f"no bounds box in {bounds!r}; expected '[x1,y1][x2,y2]'")
    return tuple(int(group) for group in found.groups())  # type: ignore[return-value]


def _screen_of(root: ElementTree.Element) -> tuple[int, int]:
    """The window's right and bottom edge, off the hierarchy's own root frame."""
    first = next(root.iter("node"), None)
    if first is None or not first.get("bounds"):
        raise ValueError("no node with bounds in the dump; expected the hierarchy's root frame")
    _, _, right, bottom = bounds_of(first.get("bounds", ""))
    return right, bottom


def center_of(
    dump: str,
    label: str,
    *,
    enabled_only: bool = False,
    focused_only: bool = False,
    on_screen_only: bool = False,
    text_view_only: bool = False,
    last: bool = False,
    by_id: bool = False,
) -> tuple[int, int] | None:
    """The centre of the first node whose text or content description contains [label].

    The last with [last], which is how a dialog's action is told from its title: both read
    "Delete", and the button is the lower one. With [by_id] the match is on `resource-id` equality
    instead, for a Compose `testTag` whose label another node also carries.
    """
    root = ElementTree.fromstring(dump)
    right, bottom = _screen_of(root) if on_screen_only else (0, 0)
    found_center: tuple[int, int] | None = None
    for node in root.iter("node"):
        if enabled_only and node.get("enabled") != "true":
            continue
        if focused_only and node.get("focused") != "true":
            continue
        if text_view_only and node.get("class") != _TEXT_VIEW:
            continue
        if by_id:
            named = label == node.get("resource-id", "")
        else:
            named = label in node.get("text", "") or label in node.get("content-desc", "")
        if not named:
            continue
        left, top, node_right, node_bottom = bounds_of(node.get("bounds", ""))
        center = (left + node_right) // 2, (top + node_bottom) // 2
        if on_screen_only and not (0 <= center[0] <= right and 0 <= center[1] <= bottom):
            continue
        if not last:
            return center
        found_center = center
    return found_center


def main(argv: list[str]) -> int:
    flags = {argument for argument in argv if argument.startswith("--")}
    positional = [argument for argument in argv if not argument.startswith("--")]
    if len(positional) != 2 or flags - _FLAGS:
        raise SystemExit(
            f"usage: {pathlib.Path(sys.argv[0]).name} <ui.xml> <label> "
            "[--enabled] [--focused] [--on-screen] [--text-view] [--last] [--id]"
        )
    center = center_of(
        pathlib.Path(positional[0]).read_text(encoding="utf-8"),
        positional[1],
        enabled_only="--enabled" in flags,
        focused_only="--focused" in flags,
        on_screen_only="--on-screen" in flags,
        text_view_only="--text-view" in flags,
        last="--last" in flags,
        by_id="--id" in flags,
    )
    if center is None:
        requirement = " ".join(sorted(flags)) or "matching"
        matched_by = "resource-id" if "--id" in flags else "text or content-desc"
        raise SystemExit(f"no {requirement} node whose {matched_by} matches {positional[1]!r} in {positional[0]}")
    print(f"{center[0]} {center[1]}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
