#!/usr/bin/env python3
"""How a Python property run is bounded and how a failure is replayed, in one home (ADR-0211).

The JVM half is `app/src/test/java/com/jupydroid/app/property/PropertyRuns.kt`; this is the same two
decisions for the scripts the commit gate runs, in the runner those tests use. hypothesis does not
print the seed of a failing run - it prints the falsifying example and, under CI, a blob - so a
failure in a log would not say how to repeat it. This module draws the seed, hands it to
`hypothesis.seed`, and prints `JUPYDROID_PROPERTY_SEED=<seed>` when the property fails: a fixed seed
produces the same test cases, so setting that variable replays the run.

No seed is committed as a default, and no example database is kept (`database=None`): the seed is the
replay, and a stored example would be a second record keyed to the test rather than to the run. The
deadline is off because a wall clock on a shared host measures the neighbours, and the iteration
count is the budget the whole suite pays - a property that needs more than this to fail is one whose
generator is not aimed at the class yet.

```
@runs(st.integers(0, 9))
def test_a_digit_is_not_five(self, digit):
    self.assertNotEqual(5, digit)
# a failure prints JUPYDROID_PROPERTY_SEED=1234567890; re-run with that set to replay the same input
```

Tests in property_runs_test.py.
"""

from __future__ import annotations

import os
import secrets
import tempfile
from collections.abc import Callable
from functools import wraps
from pathlib import Path
from typing import Any

from hypothesis import given, seed, settings
from hypothesis.strategies import SearchStrategy

#: Examples a property runs before it passes. The JVM property suite pays the same count per property.
MAX_EXAMPLES = 200

#: The knob a repeated failure is run with; named once so a log line and a command agree.
SEED_VARIABLE = "JUPYDROID_PROPERTY_SEED"

#: Bits drawn for a run without the knob: positive, so a seed reads as the number a person copies.
_SEED_BITS = 63

#: hypothesis's own knob for where it keeps its cache of constant strategies.
STORAGE_VARIABLE = "HYPOTHESIS_STORAGE_DIRECTORY"

#: Where that cache lives: the system's scratch, never a checkout.
STORAGE_DIRECTORY = Path(tempfile.gettempdir()) / "jupydroid-hypothesis"

# hypothesis writes `.hypothesis` under the working directory by default, which is `scripts/` when
# the suite is run from there - and a gate that walks the tree then reads a file with no prose
# scanner (`check_doc_citations.py` found `constants/<hash>` that way). The cache is tool state, not
# repository content, so it is put outside every checkout; a caller's own value still wins.
os.environ.setdefault(STORAGE_VARIABLE, str(STORAGE_DIRECTORY))


def runs(*strategies: SearchStrategy[Any]) -> Callable[[Callable[..., None]], Callable[..., None]]:
    """[check] as a property over [strategies], bounded at [MAX_EXAMPLES], naming its seed on failure.

    Args:
        strategies: what each generated argument is drawn from, left to right.

    Returns:
        A decorator for one test method. On a failure it prints `JUPYDROID_PROPERTY_SEED=<seed>` and
        re-raises, so the failure keeps the traceback the runner reports and gains the replay.
    """
    chosen = _chosen_seed()

    def decorate(check: Callable[..., None]) -> Callable[..., None]:
        bounded = settings(max_examples=MAX_EXAMPLES, deadline=None, database=None)(check)
        property_test = seed(chosen)(given(*strategies)(bounded))
        return _replaying_on_failure(property_test, chosen)

    return decorate


def _replaying_on_failure(property_test: Callable[..., None], chosen: int) -> Callable[..., None]:
    """[property_test] with the seed printed ahead of any exception it raises."""

    @wraps(property_test)
    def replayable(*arguments: Any, **keywords: Any) -> None:
        try:
            property_test(*arguments, **keywords)
        except Exception:
            print(f"{SEED_VARIABLE}={chosen}")
            raise

    return replayable


def _chosen_seed() -> int:
    """The seed this run takes: [SEED_VARIABLE] when it is set, a fresh draw otherwise.

    Raises:
        ValueError: the variable holds something that is not a decimal integer, named with the shape
            expected.
    """
    value = os.environ.get(SEED_VARIABLE)
    if value is None:
        return secrets.randbits(_SEED_BITS)
    try:
        return int(value)
    except ValueError as error:
        raise ValueError(
            f"{SEED_VARIABLE}={value!r} is not an integer seed; expected a decimal integer such as 1234567890"
        ) from error
