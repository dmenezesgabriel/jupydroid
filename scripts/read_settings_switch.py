#!/usr/bin/env python3
"""Which state a Settings row's switch is in, read out of a `uiautomator dump`.

A row of the Settings screen is one node the platform reports as `checkable`, with its title drawn as
a `TextView` inside it (`SettingsToggleRow`, `app/src/main/java/com/jupydroid/app/ui/settings/
SettingsScreen.kt`), so the state is the `checked` attribute of the checkable node whose bounds hold
the title's own centre. That is what Accessibility Scanner and a screen reader read, and it is the
only place the switch's state exists before it is written to disk.

    adb shell uiautomator dump /sdcard/ui.xml && adb exec-out cat /sdcard/ui.xml > window.xml
    python3 scripts/read_settings_switch.py window.xml "Wrap code lines"   # prints on or off

Exits 1 when no row is named that, or when the row holds no checkable node - a dump of a screen the
row is not on says so rather than guessing a state.

**A measurement, not a gate.** A driver is what decides whether a state is the one it meant.

Tests in read_settings_switch_test.py.
"""

from __future__ import annotations

import re
import sys
import xml.etree.ElementTree as ElementTree

BOUNDS = re.compile(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]")


def bounds_of(node: ElementTree.Element) -> tuple[int, int, int, int] | None:
    """The node's `[left,top][right,bottom]` as four numbers, or None when it states no bounds."""
    match = BOUNDS.search(node.get("bounds") or "")
    if match is None:
        return None
    left, top, right, bottom = (int(group) for group in match.groups())
    return left, top, right, bottom


def holds(outer: tuple[int, int, int, int], point: tuple[int, int]) -> bool:
    """Whether [point] lies within [outer]."""
    left, top, right, bottom = outer
    x, y = point
    return left <= x <= right and top <= y <= bottom


def checked_state(dump: str, title: str) -> bool:
    """Whether the switch of the row titled [title] is on.

    >>> checked_state(dump_text, "Wrap code lines")  # True when its row reads checked="true"
    """
    root = ElementTree.fromstring(dump)
    titles = [node for node in root.iter("node") if (node.get("text") or "") == title and bounds_of(node) is not None]
    if not titles:
        raise LookupError(f"no node is titled {title!r}")
    centre = titles[0]
    left, top, right, bottom = bounds_of(centre)  # type: ignore[misc]
    point = ((left + right) // 2, (top + bottom) // 2)
    rows = [
        node
        for node in root.iter("node")
        if node.get("checkable") == "true" and bounds_of(node) is not None and holds(bounds_of(node), point)  # type: ignore[arg-type]
    ]
    if not rows:
        raise LookupError(f"the row titled {title!r} holds no switch")
    # The innermost row that holds the title is the one the title names.
    inner = min(rows, key=lambda node: _area(bounds_of(node)))  # type: ignore[arg-type]
    return inner.get("checked") == "true"


def _area(bounds: tuple[int, int, int, int]) -> int:
    left, top, right, bottom = bounds
    return (right - left) * (bottom - top)


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print('usage: read_settings_switch.py <dump.xml> "<row title>"', file=sys.stderr)
        return 2
    try:
        state = checked_state(open(argv[1], encoding="utf-8").read(), argv[2])
    except LookupError as missing:
        print(f"FAIL: {missing}", file=sys.stderr)
        return 1
    print("on" if state else "off")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
