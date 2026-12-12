#!/usr/bin/env python3
"""Working Agreement (AGENTS.md): a release's profile states the journeys it is judged on.

AGP compiles a release's baseline profile from two halves: the rules the libraries declare, and the
rules in `app/src/main/baseline-prof.txt` (`VariantSources.getArtProfile` reads that file beside
`AndroidManifest.xml`). The library half alone shipped 8,070 rules and one app class in
`profgen dumpProfile`, and no rule for the launch - a release whose own code is interpreted while
its dependencies are compiled.

This gate reads the app's half, as the file a release build consumes. It does not judge how the
rules were captured (that is `scripts/collect-baseline-profile.sh`, run on the tablet); it judges
that the committed artifact is a profile of *this app*: every line a rule, the class the launch
starts in among them, and enough of the app's own rules that the file is the capture rather than a
token of it.

**A gate, not a measurement.** `scripts/collect-baseline-profile.sh` regenerates the file from a
run of the release build on `SM-X216B`, and `profgen dumpProfile` over the release APK is what
shows the profile the release actually carries.

    python3 scripts/check_baseline_profile.py app/src/main/baseline-prof.txt

Tests in check_baseline_profile_test.py.
"""

from __future__ import annotations

import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

#: AGP's path for an app's own profile rules, read beside `AndroidManifest.xml` by
#: `VariantSources.getArtProfile` (https://developer.android.com/topic/performance/baselineprofiles/overview).
PROFILE_PATH = "app/src/main/baseline-prof.txt"

#: One ART human-readable-profile rule: optional `H`/`S`/`P` flags, a class descriptor, and either
#: nothing (a class rule) or `->method(params)return` (a method rule). `pm dump-profiles
#: --dump-classes-and-methods` emits this form and no wildcards, so none are accepted here; the `-`
#: a Kotlin mangled name carries (`invoke-3p2s80s`) is a legal dex name and is part of the rule.
RULE = re.compile(
    r"^(?:[HSP]+)?(L[^;\s]+;)(?:->([\w$<>-]+)\(([^)]*)\)(\[*(?:[VZBSCIJFD]|L[^;\s]+;)))?$",
)

#: The class the launch starts in. Every journey a capture drives begins here, so a profile of the
#: libraries alone cannot name it.
MAIN_ACTIVITY = "Lcom/jupydroid/app/MainActivity;"

#: What `Lcom/jupydroid/` must contribute before the file counts as the app's capture. The
#: library-only release carried **0** app rules; a capture carries **6,375-6,425** over the launch,
#: the Spaces home, the notebook and its scroll (two runs of the same journey differ by what the
#: runtime had compiled). The floor sits at under a third of a capture - far above the libraries'
#: half, and low enough that a refactor is not a false failure.
MINIMUM_APP_RULES = 2_000

#: The one package prefix the app's own dex carries, extensions included (`:extension-api`,
#: `:extensions/git`, `:extensions/ai` are compiled into it).
APP_PACKAGE = "Lcom/jupydroid/"


def rules(text: str) -> tuple[str, ...]:
    """Every non-blank line of one profile, stripped.

    ```
    rules("HSPLcom/x/Y;->a()V\\n\\n")  # -> ("HSPLcom/x/Y;->a()V",)
    ```
    """
    return tuple(line.strip() for line in text.splitlines() if line.strip())


def unparsable_lines(lines: tuple[str, ...]) -> list[str]:
    """Every line that is not an ART human-readable-profile rule, in file order.

    ```
    unparsable_lines(("HSPLcom/x/Y;->a()V", "see the capture log"))  # -> ["see the capture log"]
    ```
    """
    return [line for line in lines if line.strip() and RULE.match(line) is None]


def rule_class(rule: str) -> str:
    """The class descriptor a rule targets; the flags and the method come off.

    ```
    rule_class("HSPLcom/x/Y;->a()V")  # -> "Lcom/x/Y;"
    ```
    """
    return RULE.match(rule).group(1)  # type: ignore[union-attr]


def app_rule_count(lines: tuple[str, ...]) -> int:
    """How many rules reach a class in the app's own dex, extensions included.

    ```
    app_rule_count(("HSPLcom/jupydroid/app/MainActivity;->onCreate(Landroid/os/Bundle;)V",))  # -> 1
    ```
    """
    return sum(1 for line in lines if RULE.match(line) and rule_class(line).startswith(APP_PACKAGE))


def problems(lines: tuple[str, ...], path: str = PROFILE_PATH, minimum: int = MINIMUM_APP_RULES) -> list[str]:
    """Every way the profile is not this app's own capture, each naming the line or the count it read.

    ```
    problems(("HSPLa01;-><init>(I)V",))  # -> two findings: no MainActivity rule, 0 app rules
    ```
    """
    findings = [
        f"{path}: {line!r} is not a profile rule; expected '[HSP]L<class>;[->method(params)return]'"
        for line in unparsable_lines(lines)
    ]
    if not any(rule_class(line) == MAIN_ACTIVITY for line in lines if RULE.match(line)):
        findings.append(
            f"{path}: no rule reaches {MAIN_ACTIVITY}; "
            "expected the class every journey starts in, which a library-only profile cannot name",
        )
    counted = app_rule_count(lines)
    if counted < minimum:
        findings.append(
            f"{path}: {counted} rules reach {APP_PACKAGE}, below the {minimum} a capture of the launch "
            "and the notebook carries; expected the app's own rules beside the libraries'",
        )
    return findings


def report(path: str, lines: tuple[str, ...], findings: list[str]) -> str:
    """What was read and what is wrong with it, as one printable block."""
    rows = [
        f"profile: {path}",
        f"rules: {len(lines)}",
        f"app rules: {app_rule_count(lines)}",
        f"classes named: {len({rule_class(line) for line in lines if RULE.match(line)})}",
        *(findings or [f"ok: the profile states the launch and {MINIMUM_APP_RULES}+ of the app's own rules"]),
    ]
    return "\n".join(rows)


def main(argv: list[str], root: pathlib.Path = ROOT) -> int:
    """Exit 1 naming each finding; 0 when the profile states the app's own launch."""
    path = pathlib.Path(argv[0]) if argv else root / PROFILE_PATH
    try:
        lines = rules(path.read_text())
    except OSError as error:
        print(f"{path}: {error.strerror}; expected the profile collect-baseline-profile.sh writes")
        return 1
    findings = problems(lines, str(path))
    print(report(str(path), lines, findings))
    return 1 if findings else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
