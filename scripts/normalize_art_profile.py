#!/usr/bin/env python3
"""Turns what `pm dump-profiles --dump-classes-and-methods` writes into the rules a baseline profile
carries.

ART's dump is a superset of the human-readable baseline-profile format: a method line may carry an
inline-cache annotation after its signature (`+]Lcls;…`, the call sites the runtime saw), and the
class section may name array types (`[Landroidx/…;`). Neither is a baseline-profile rule, and
`profgen bin` - the compiler behind AGP's `assets/dexopt/baseline.prof` - compiles a line carrying
either to nothing, silently: a rule with the annotation measured a 25-byte, empty profile, and so
did an array class, where the same rule without them compiled. The annotation belongs to profile
aggregation, not to ahead-of-time compilation.

A line that is neither is kept as it stands, so `scripts/check_baseline_profile.py` names it rather
than the profile quietly shrinking.

    python3 scripts/normalize_art_profile.py dump-prof.txt > app/src/main/baseline-prof.txt

Tests in normalize_art_profile_test.py.
"""

from __future__ import annotations

import pathlib
import sys

#: A class rule for an array type; a baseline profile has no method to compile from it.
ARRAY_CLASS = "["

#: Where ART's inline-cache annotation starts: after the signature, never inside one (a dex method
#: name cannot carry `+`).
INLINE_CACHE = "+"


def baseline_rules(text: str) -> tuple[str, ...]:
    """One dump's lines as baseline-profile rules, in the order the runtime wrote them.

    ```
    baseline_rules("HPLcom/x/Y;->a()V+]Lkotlin/Unit;\\n")  # -> ("HPLcom/x/Y;->a()V",)
    ```
    """
    kept: dict[str, None] = {}
    for line in text.splitlines():
        stripped = line.strip()
        if not stripped or stripped.startswith(ARRAY_CLASS):
            continue
        kept.setdefault(stripped.split(INLINE_CACHE, 1)[0])
    return tuple(kept)


def main(argv: list[str]) -> int:
    """Read one dump and write its baseline rules; no argument reads stdin, none writes stdout."""
    path = pathlib.Path(argv[0]) if argv else None
    text = path.read_text() if path is not None else sys.stdin.read()
    sys.stdout.write("\n".join(baseline_rules(text)) + "\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
